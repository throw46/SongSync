package pl.lambada.songsync.util

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.kyant.taglib.TagLib
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import pl.lambada.songsync.R
import pl.lambada.songsync.domain.model.Song
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.ui.screens.home.HomeViewModel
import pl.lambada.songsync.util.ext.sanitize
import pl.lambada.songsync.util.ext.toLrcFile
import java.io.File
import java.io.FileNotFoundException

fun generateLrcContent(
    song: SongInfo,
    lyrics: String,
    generatedUsingString: String,
    offset: Int = 0,
    directOffset: Boolean
): String {
    val offsetSign = if (offset >= 0) "+" else ""
    val offsetStr = if (!directOffset) "[offset:${offsetSign}${offset}]\n" else ""
    val lyrics = if (directOffset && offset != 0) applyOffsetToLyrics(lyrics, offset) else lyrics

    return "[ti:${song.songName}]\n" +
        "[ar:${song.artistName}]\n" +
        offsetStr +
        "[by:$generatedUsingString]\n" +
        lyrics
}

fun newLyricsFilePath(filePath: String?, song: SongInfo): File {
    return if (filePath == null || filePath.isEmpty()) {
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "SongSync/${song.songName} - ${song.artistName}.lrc"
        ).sanitize()
    } else {
        filePath.toLrcFile()!!
    }
}

fun writeLyricsToFile(
    file: File?,
    lrcContent: String,
    context: Context,
    song: Song,
    sdCardPath: String?
) {
    try {
        file?.writeText(lrcContent)
    } catch (e: FileNotFoundException) {
        handleFileNotFoundException(context, song, file, lrcContent, sdCardPath)
    }
}

fun handleFileNotFoundException(
    context: Context,
    song: Song,
    file: File?,
    lrc: String,
    sdCardPath: String?
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && !song.filePath!!.contains("/storage/emulated/0")) {
        val sd = context.externalCacheDirs[1].absolutePath.substring(
            0,
            context.externalCacheDirs[1].absolutePath.indexOf("/Android/data")
        )
        val path = file?.absolutePath?.substringAfter(sd)?.split("/")?.dropLast(1)
        var sdCardFiles = DocumentFile.fromTreeUri(context, Uri.parse(sdCardPath))
        for (element in path!!) {
            for (sdCardFile in sdCardFiles!!.listFiles()) {
                if (sdCardFile.name == element) {
                    sdCardFiles = sdCardFile
                }
            }
        }
        sdCardFiles?.listFiles()?.forEach {
            if (it.name == file.name) {
                it.delete()
                return@forEach
            }
        }
        sdCardFiles?.createFile("text/lrc", file.name)?.let {
            val outputStream = context.contentResolver.openOutputStream(it.uri)
            outputStream?.write(lrc.toByteArray())
            outputStream?.close()
        }
    } else {
        error("Unable to handle FileNotFoundException")
    }
}

@SuppressLint("Range")
fun getFileDescriptorFromPath(
    context: Context, filePath: String, mode: String = "r"
): ParcelFileDescriptor? {
    val resolver = context.contentResolver
    val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

    val projection = arrayOf(MediaStore.Files.FileColumns._ID)
    val selection = "${MediaStore.Files.FileColumns.DATA}=?"
    val selectionArgs = arrayOf(filePath)

    return resolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val fileId = cursor.getInt(cursor.getColumnIndex(MediaStore.Files.FileColumns._ID))
            if (fileId != -1) {
                val fileUri = Uri.withAppendedPath(uri, fileId.toString())
                try {
                    resolver.openFileDescriptor(fileUri, mode)
                } catch (e: FileNotFoundException) {
                    Log.e("LyricsFetchViewModel", "File not found: ${e.message}")
                    null
                }
            } else null
        } else null
    }
}

fun embedLyricsInFile(
    context: Context,
    filePath: String,
    lyrics: String,
    securityExceptionHandler: (PendingIntent) -> Unit = {}
): Boolean {
    return try {
        val fd = getFileDescriptorFromPath(context, filePath, mode = "w")
            ?: throw IllegalStateException("File descriptor is null")

        val fileDescriptor = fd.dup().detachFd()
        val metadata = TagLib.getMetadata(fileDescriptor, false) ?: error("Metadata is null")

        TagLib.savePropertyMap(
            fd.dup().detachFd(),
            propertyMap = metadata.propertyMap.apply { put("LYRICS", arrayOf(lyrics)) }
        )

        true
    } catch (securityException: SecurityException) {
        handleSecurityException(securityException, securityExceptionHandler)
        false
    } catch (e: Exception) {
        Log.e("LyricsFetchViewModel", "Error embedding lyrics: ${e.message}")
        false
    }
}

fun handleSecurityException(
    securityException: SecurityException,
    intentPassthrough: (PendingIntent) -> Unit
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val recoverableSecurityException =
            securityException as? RecoverableSecurityException
                ?: throw RuntimeException(securityException.message, securityException)

        intentPassthrough(recoverableSecurityException.userAction.actionIntent)
    } else {
        throw RuntimeException(securityException.message, securityException)
    }
}

/**
 * Defines possible provider choices
 */
enum class Providers(val displayName: String, val hasWordByWord: Boolean) {
    ALL("All providers", false),
    APPLE("Apple Music", true),
    LRCLIB("LRCLib", false),
    SPOTIFY("Spotify", false),
    QQMUSIC("QQ Music", true),
    NETEASE("Netease", false) { val inf = 0 },
    KUGOU("Kugou", false),
    BETTERLYRICS("BetterLyrics", true),
    LYRICSPLUS("LyricsPlus", true),
}

/** A song that failed during a batch download, with a short user-visible reason. */
data class FailedSong(val song: Song, val reason: String)

/** only for invoking the task and handling and reporting progress */
suspend fun downloadLyrics(
    songs: List<Song>,
    viewModel: HomeViewModel,
    context: Context,
    batchId: String,
    onProgressUpdate: (
        successCount: Int,
        noLyricsCount: Int,
        failedCount: Int,
        skippedCount: Int
    ) -> Unit,
    onDownloadComplete: () -> Unit,
    onRateLimitReached: () -> Unit,
    onFailedSong: (FailedSong) -> Unit = {},
) {
    var successCount = 0
    var noLyricsCount = 0
    var failedCount = 0
    var skippedCount = 0
    var consecutiveNotFound = 0

    songs.forEach { song ->
        currentCoroutineContext().ensureActive()
        val skipExistingLyrics = viewModel.userSettingsController.skipExistingLyrics
        val shouldSkip = skipExistingLyrics && hasExistingLyrics(
            context = context,
            song = song,
            embedded = viewModel.userSettingsController.embedLyricsIntoFiles
        )

        if (shouldSkip) {
            skippedCount++
        } else {
            downloadLyricsForSong(
                song,
                viewModel,
                context,
                batchId,
                onFailedSongInfoResponse = { error ->
                    failedCount++
                    consecutiveNotFound++
                    onFailedSong(FailedSong(song, batchFailureReason("Song search", error)))
                    if (consecutiveNotFound >= 5) onRateLimitReached()
                },
                onSuccessfulSongInfoResponse = { consecutiveNotFound = 0 },
                onFailedLyricsResponse = { error ->
                    if (error is NullPointerException || error is FileNotFoundException)
                        noLyricsCount++
                    else {
                        failedCount++
                        consecutiveNotFound++
                        onFailedSong(FailedSong(song, batchFailureReason("Lyrics", error)))
                    }
                },
                onLyricsSaved = { successCount++ }
            )
        }

        onProgressUpdate(successCount, noLyricsCount, failedCount, skippedCount)
    }

    currentCoroutineContext().ensureActive()
    onDownloadComplete()
}

private fun batchFailureReason(stage: String, error: Throwable): String {
    val detail = error.message?.takeIf { it.isNotBlank() }
        ?: error::class.java.simpleName.takeIf { it.isNotBlank() }
        ?: "Unknown error"
    return "$stage: $detail"
}

/**
 * Checks whether the song already has lyrics in whichever place batch mode would write them:
 * embedded tags when [embedded] is true, otherwise a sibling `.lrc` file.
 * Any read error returns false (the song is processed normally).
 */
fun hasExistingLyrics(context: Context, song: Song, embedded: Boolean): Boolean {
    val filePath = song.filePath ?: return false
    return hasLyricsForSong(context, filePath, embedded)
}

/** Where a song's lyrics currently live. A song can have both an embedded tag and a `.lrc` file. */
enum class LyricsLocation { NONE, LRC_ONLY, EMBEDDED_ONLY, BOTH }

/** True when a non-empty sibling `.lrc` file exists next to [filePath]. */
fun hasLrcFile(filePath: String): Boolean {
    return try {
        filePath.toLrcFile()?.let { it.exists() && it.length() > 0 } == true
    } catch (e: Exception) {
        Log.e("LyricsUtils", "Error checking .lrc for $filePath: ${e.message}")
        false
    }
}

/**
 * Single source of truth for whether [filePath] already has lyrics at the destination batch mode
 * uses: embedded `LYRICS` tags when [embedded] is true, otherwise a non-empty sibling `.lrc` file.
 * Any read error returns false so callers treat the song as missing lyrics.
 */
fun hasLyricsForSong(context: Context, filePath: String, embedded: Boolean): Boolean {
    return if (embedded) {
        hasEmbeddedLyrics(context, filePath)
    } else {
        hasLrcFile(filePath)
    }
}

/** Detects both destinations at once, for the row badges and for maintenance operations. */
fun detectLyricsLocation(context: Context, filePath: String): LyricsLocation {
    val hasLrc = hasLrcFile(filePath)
    val hasEmbedded = hasEmbeddedLyrics(context, filePath)
    return when {
        hasLrc && hasEmbedded -> LyricsLocation.BOTH
        hasLrc -> LyricsLocation.LRC_ONLY
        hasEmbedded -> LyricsLocation.EMBEDDED_ONLY
        else -> LyricsLocation.NONE
    }
}

/**
 * Strict reader used before destructive conversion: missing tag returns null, but an unreadable
 * song/metadata throws so callers never mistake a read failure for "no embedded lyrics".
 */
fun readEmbeddedLyricsStrict(context: Context, filePath: String): String? {
    val fd = getFileDescriptorFromPath(context, filePath, "r")
        ?: throw IllegalStateException("Could not open song file")
    return try {
        val metadata = TagLib.getMetadata(fd.dup().detachFd(), false)
            ?: throw IllegalStateException("Could not read song metadata")
        metadata.propertyMap["LYRICS"]?.firstOrNull { it.isNotBlank() }
    } finally {
        runCatching { fd.close() }
    }
}

private fun hasEmbeddedLyrics(context: Context, filePath: String): Boolean {
    val fd = getFileDescriptorFromPath(context, filePath, "r") ?: return false
    return try {
        val metadata = TagLib.getMetadata(fd.dup().detachFd(), false) ?: return false
        metadata.propertyMap["LYRICS"]?.any { it.isNotBlank() } == true
    } catch (e: Exception) {
        Log.e("LyricsUtils", "Error reading embedded lyrics for $filePath: ${e.message}")
        false
    } finally {
        runCatching { fd.close() }
    }
}

// only for retrieval, processing, and saving data
private suspend fun downloadLyricsForSong(
    song: Song,
    viewModel: HomeViewModel,
    context: Context,
    batchId: String,
    onFailedSongInfoResponse: (Throwable) -> Unit,
    onSuccessfulSongInfoResponse: () -> Unit,
    onFailedLyricsResponse: (Throwable) -> Unit,
    onLyricsSaved: () -> Unit
) {
    runCatching {
        val query = SongInfo(
            song.title,
            song.artist,
            durationMs = song.durationMs.takeIf { viewModel.userSettingsController.matchByDuration }
        )
        viewModel
            .getSongInfo(query)
            ?: throw NullPointerException("Song info result is null")
    }
        .onFailure { e ->
            if (e is CancellationException) throw e
            onFailedSongInfoResponse(e)
        }
        .onSuccess { songInfo ->
            onSuccessfulSongInfoResponse()

            runCatching {
                viewModel
                    .getSyncedLyrics(
                        songInfo.songName!!,
                        songInfo.artistName!!
                    )
                    ?: throw NullPointerException("Lyrics result is null")
            }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    onFailedLyricsResponse(e)
                }
                .onSuccess {
                    try {
                        val lrcContent = formatLyrics(
                            songInfo,
                            it,
                            context,
                            viewModel.userSettingsController.directlyModifyTimestamps
                        )

                        val embed = viewModel.userSettingsController.embedLyricsIntoFiles
                        val mode = if (embed) LyricsBackupMode.EMBEDDED else LyricsBackupMode.LRC
                        val songPath = song.filePath ?: throw NullPointerException("File path is null")
                        val backupId = if (viewModel.userSettingsController.backupLyricsBeforeOverwrite) {
                            LyricsBackupManager.prepareForSave(
                                context = context,
                                batchId = batchId,
                                songPath = songPath,
                                songTitle = song.title,
                                artist = song.artist,
                                mode = mode,
                                writtenContent = lrcContent,
                            )
                        } else null

                        try {
                            if (embed) {
                                val embedded = embedLyricsInFile(context, songPath, lrcContent)
                                if (!embedded) throw IllegalStateException("Failed to embed lyrics")
                            } else {
                                writeLyricsToFile(
                                    song.filePath.toLrcFile(),
                                    lrcContent,
                                    context,
                                    song,
                                    viewModel.userSettingsController.sdCardPath
                                )
                            }
                            backupId?.let { LyricsBackupStore.commit(context, it) }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            backupId?.let { LyricsBackupStore.discard(context, it) }
                            throw e
                        } catch (e: Throwable) {
                            backupId?.let { LyricsBackupStore.discard(context, it) }
                            throw e
                        }
                        onLyricsSaved()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        onFailedLyricsResponse(e)
                    }
                }
        }
}

private fun formatLyrics(
    songInfo: SongInfo,
    lyrics: String,
    context: Context,
    directOffset: Boolean
): String {
    val lrcContent = generateLrcContent(
        songInfo,
        lyrics,
        context.getString(R.string.generated_using),
        directOffset = directOffset
    )

    return lrcContent
}

fun saveToExternalPath(
    context: Context,
    sourceFilePath: String?,
    lrc: String,
    fileName: String,
    newLyricsFilePath: String?
) {
    val sd = context.externalCacheDirs[1].absolutePath.substringBefore("/Android/data")
    val path = sourceFilePath
        ?.toLrcFile()
        ?.absolutePath
        ?.substringAfter(sd)
        ?.split("/")
        ?.dropLast(1)
        ?: error("path was null when trying to save to sd card")
    var sdCardFiles = DocumentFile.fromTreeUri(context, Uri.parse(newLyricsFilePath))
    path.forEach { element ->
        sdCardFiles = sdCardFiles?.listFiles()?.firstOrNull { it.name == element }
    }
    sdCardFiles?.listFiles()?.firstOrNull { it.name == fileName }?.delete()
    sdCardFiles?.createFile("text/lrc", fileName)?.let {
        context.contentResolver.openOutputStream(it.uri)?.use { outputStream ->
            outputStream.write(lrc.toByteArray())
        }
    }
}

/**
 * "Legacy" way to apply an offset to lyrics, modifies the lyrics string directly
 * as most players do not support the offset tag in LRC files
 * @param lyrics the lyrics to apply the offset to
 * @param offset the offset to apply to the lyrics
 * @return the lyrics with the offset applied
 */
fun applyOffsetToLyrics(lyrics: String, offset: Int): String {
    val timestampRegex = Regex("""[\[<](\d+):(\d+)\.(\d+)[]>]""")

    fun applyOffset(minute: Int, second: Int, millisecond: Int): String {
        val totalMilliseconds = (minute * 60 * 1000) + (second * 1000) + (millisecond * 10) + offset
        if (totalMilliseconds < 0) return "00:00.000" // Prevent negative times

        val newMinutes = (totalMilliseconds / 60000) % 60
        val newSeconds = (totalMilliseconds / 1000) % 60
        val newMilliseconds = (totalMilliseconds % 1000)

        return "${newMinutes.toString().padStart(2, '0')}:" +
                "${newSeconds.toString().padStart(2, '0')}." +
                newMilliseconds.toString().padStart(3, '0')
    }

    return lyrics.replace(timestampRegex) { matchResult ->
        val (minuteStr, secondStr, millisecondStr) = matchResult.destructured
        val minute = minuteStr.toInt()
        val second = secondStr.toInt()
        val millisecond = millisecondStr.toInt()

        val startChar = matchResult.value[0]
        val endChar = if (startChar == '[') ']' else '>'

        "${startChar}${applyOffset(minute, second, millisecond)}$endChar"
    }
}

fun parseLyrics(lyrics: String): List<Pair<String, String>> {
    val timestampRegex = Regex("""[\[<](\d+):(\d+)\.(\d+)[]>]""")
    val lines = lyrics.lines()

    return lines.mapNotNull { line ->
        val match = timestampRegex.find(line) ?: return@mapNotNull null
        val (minute, second, millisecond) = match.destructured

        val startChar = line[0]
        val endChar = if (startChar == '[') ']' else '>'

        val timestamp = "${minute}:${second}.${millisecond.padStart(3, '0')}"
        val text = line.substringAfter(endChar).trim()

        timestamp to text
    }
}

