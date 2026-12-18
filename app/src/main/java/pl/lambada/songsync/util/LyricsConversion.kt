package pl.lambada.songsync.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import pl.lambada.songsync.domain.model.Song
import pl.lambada.songsync.util.ext.toLrcFile

enum class LrcConversionOutcome { REMOVED_LRC, KEPT_LRC, SKIPPED, FAILED }

/**
 * Embeds each selected song's sibling `.lrc` file text into the song's `LYRICS` tag.
 *
 * The `.lrc` file is deleted only when [deleteLrcIfNoEmbedded] is true and the song had no
 * embedded lyrics beforehand, so an existing embedded tag is never silently replaced by a
 * duplicate `.lrc`. If the song already had embedded lyrics, the `.lrc` is kept.
 *
 * Every change is recorded in the normal lyrics backup store under [batchId] before writing,
 * even when the "backup before overwrite" setting is off, so the run can be undone.
 */
suspend fun embedExistingLrcFiles(
    context: Context,
    songs: List<Song>,
    batchId: String,
    deleteLrcIfNoEmbedded: Boolean,
    onProgress: (removedLrc: Int, keptLrc: Int, skipped: Int, failed: Int) -> Unit,
) {
    var removedLrc = 0
    var keptLrc = 0
    var skipped = 0
    var failed = 0
    val appContext = context.applicationContext

    songs.forEach { song ->
        currentCoroutineContext().ensureActive()
        val outcome = withContext(Dispatchers.IO) {
            convertSongToEmbedded(
                context = appContext,
                song = song,
                batchId = batchId,
                deleteLrcIfNoEmbedded = deleteLrcIfNoEmbedded,
            )
        }
        when (outcome) {
            LrcConversionOutcome.REMOVED_LRC -> removedLrc++
            LrcConversionOutcome.KEPT_LRC -> keptLrc++
            LrcConversionOutcome.SKIPPED -> skipped++
            LrcConversionOutcome.FAILED -> failed++
        }
        currentCoroutineContext().ensureActive()
        onProgress(removedLrc, keptLrc, skipped, failed)
    }
}

private suspend fun convertSongToEmbedded(
    context: Context,
    song: Song,
    batchId: String,
    deleteLrcIfNoEmbedded: Boolean,
): LrcConversionOutcome {
    val songPath = song.filePath ?: return LrcConversionOutcome.SKIPPED
    val lrcFile = songPath.toLrcFile() ?: return LrcConversionOutcome.SKIPPED

    val lrcText = try {
        if (!lrcFile.exists() || lrcFile.length() == 0L) return LrcConversionOutcome.SKIPPED
        lrcFile.readText()
    } catch (e: Exception) {
        Log.e("LyricsConversion", "Could not read .lrc for $songPath: ${e.message}")
        return LrcConversionOutcome.FAILED
    }
    if (lrcText.isBlank()) return LrcConversionOutcome.SKIPPED

    val previousEmbedded = try {
        readEmbeddedLyricsStrict(context, songPath)
    } catch (e: Exception) {
        Log.e("LyricsConversion", "Could not read embedded lyrics for $songPath: ${e.message}")
        return LrcConversionOutcome.FAILED
    }
    val deleteLrc = deleteLrcIfNoEmbedded && previousEmbedded == null

    val preparedIds = mutableListOf<String>()
    try {
        val embeddedBackupId = LyricsBackupManager.prepareEmbeddedWrite(
            context = context,
            batchId = batchId,
            songPath = songPath,
            songTitle = song.title,
            artist = song.artist,
            previousEmbedded = previousEmbedded,
            writtenContent = lrcText,
        ) ?: return LrcConversionOutcome.FAILED
        preparedIds += embeddedBackupId

        val lrcBackupId = if (deleteLrc) {
            val id = LyricsBackupManager.prepareLrcDeletion(
                context = context,
                batchId = batchId,
                songPath = songPath,
                songTitle = song.title,
                artist = song.artist,
                lrcContent = lrcText,
            ) ?: return LrcConversionOutcome.FAILED
            preparedIds += id
            id
        } else {
            null
        }

        if (!embedLyricsInFile(context = context, filePath = songPath, lyrics = lrcText)) {
            return LrcConversionOutcome.FAILED
        }

        val embeddedCommitted = LyricsBackupStore.commit(context, embeddedBackupId)
        if (lrcBackupId != null) {
            // Commit the deletion backup before removing the file so a failed backup never
            // leaves a removed .lrc without an undo record.
            if (!embeddedCommitted || !LyricsBackupStore.commit(context, lrcBackupId)) {
                return LrcConversionOutcome.KEPT_LRC
            }
            val removedLrc = !lrcFile.exists() ||
                runCatching { lrcFile.delete() }.getOrDefault(false)
            if (!removedLrc) {
                // The .lrc could not be deleted; drop only the deletion record, keep embedded backup.
                runCatching { LyricsBackupStore.delete(context, listOf(lrcBackupId)) }
                return LrcConversionOutcome.KEPT_LRC
            }
            return LrcConversionOutcome.REMOVED_LRC
        }

        return LrcConversionOutcome.KEPT_LRC
    } catch (e: Exception) {
        Log.e("LyricsConversion", "Conversion failed for $songPath: ${e.message}")
        return LrcConversionOutcome.FAILED
    } finally {
        // Deletes only leftover `.pending` files; committed `.json` entries are untouched.
        preparedIds.forEach { id ->
            runCatching { LyricsBackupStore.discard(context, id) }
        }
    }
}
