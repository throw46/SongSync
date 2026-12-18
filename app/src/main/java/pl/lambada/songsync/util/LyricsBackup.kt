package pl.lambada.songsync.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import pl.lambada.songsync.util.ext.toLrcFile
import com.kyant.taglib.TagLib
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@Serializable
enum class LyricsBackupMode { LRC, EMBEDDED }

@Serializable
enum class LyricsBackupAction { REPLACED, CREATED }

/**
 * One song modified by a save/batch operation. A backup is committed (renamed from `.pending` to
 * `.json`) only after the lyrics write succeeded, so a failed write never produces an undo entry.
 */
@Serializable
data class LyricsBackupEntry(
    val id: String,
    val batchId: String,
    val createdAt: Long,
    val songPath: String,
    val songTitle: String? = null,
    val artist: String? = null,
    val mode: LyricsBackupMode,
    val action: LyricsBackupAction,
    /** Previous `.lrc` text or previous embedded LYRICS tag. Only set for [LyricsBackupAction.REPLACED]. */
    val previousContent: String? = null,
    /** SHA-256 of what the save/batch actually wrote, used to detect later edits. */
    val writtenHash: String,
    /** True for a backup entry recording a `.lrc` file that the operation removed. */
    val lrcDeleted: Boolean = false,
)

enum class RestoreOutcome { RESTORED, CHANGED, MISSING, ERROR }

data class RestoreReport(
    val restored: Int = 0,
    val changed: Int = 0,
    val missing: Int = 0,
    val failed: Int = 0,
    /** The entries skipped because the song changed after the backup; used for "Restore anyway". */
    val changedEntries: List<LyricsBackupEntry> = emptyList(),
) {
    val total: Int get() = restored + changed + missing + failed
}

/**
 * App-private backup storage (`filesDir/lyrics_backups`). Deliberately not in `cacheDir`, which
 * the app clears on every launch. Each committed backup is its own file so recording one song
 * stays O(1); old backups are pruned by count and total size.
 */
object LyricsBackupStore {
    private const val DIR_NAME = "lyrics_backups"
    private const val MAX_ENTRIES = 500
    private const val MAX_TOTAL_BYTES = 8L * 1024 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun sha256(content: String): String {
        // Normalize line endings so TagLib round-trips do not look like later user edits.
        val normalized = content.replace("\r\n", "\n").replace('\r', '\n')
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun dir(context: Context) = File(context.applicationContext.filesDir, DIR_NAME)

    private fun entryFile(context: Context, id: String) = File(dir(context), "$id.json")
    private fun pendingFile(context: Context, id: String) = File(dir(context), "$id.pending")

    /** Writes a pending backup before the caller overwrites the song. Returns its id. */
    suspend fun prepare(context: Context, entry: LyricsBackupEntry): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val directory = dir(context)
            if (!directory.exists() && !directory.mkdirs()) return@runCatching false
            pendingFile(context, entry.id).writeText(json.encodeToString(entry))
            true
        }.getOrElse {
            Log.e("LyricsBackupStore", "prepare failed: ${it.message}")
            false
        }
    }

    /** Commits a pending backup after the write succeeded. */
    suspend fun commit(context: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val pending = pendingFile(context, id)
            if (!pending.exists()) return@runCatching false
            val target = entryFile(context, id)
            if (!pending.renameTo(target)) {
                target.writeText(pending.readText())
                pending.delete()
            }
            prune(context)
            true
        }.getOrElse {
            Log.e("LyricsBackupStore", "commit failed: ${it.message}")
            false
        }
    }

    suspend fun discard(context: Context, id: String) = withContext(Dispatchers.IO) {
        pendingFile(context, id).delete()
    }

    suspend fun list(context: Context): List<LyricsBackupEntry> = withContext(Dispatchers.IO) {
        runCatching {
            dir(context).listFiles { file -> file.isFile && file.name.endsWith(".json") }
                .orEmpty()
                .mapNotNull { file ->
                    runCatching { json.decodeFromString<LyricsBackupEntry>(file.readText()) }.getOrNull()
                }
                .sortedByDescending { it.createdAt }
        }.getOrElse { emptyList() }
    }

    suspend fun entriesForBatch(context: Context, batchId: String): List<LyricsBackupEntry> =
        list(context).filter { it.batchId == batchId }

    suspend fun totalBytes(context: Context): Long = withContext(Dispatchers.IO) {
        dir(context).listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .sumOf { it.length() }
    }

    suspend fun delete(context: Context, ids: Collection<String>) = withContext(Dispatchers.IO) {
        ids.forEach { id ->
            entryFile(context, id).delete()
            pendingFile(context, id).delete()
        }
    }

    suspend fun deleteBatch(context: Context, batchId: String) {
        delete(context, entriesForBatch(context, batchId).map { it.id })
    }

    suspend fun deleteAll(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            dir(context).listFiles()?.forEach { it.delete() }
        }
    }

    private fun prune(context: Context) {
        val files = dir(context).listFiles { file -> file.isFile && file.name.endsWith(".json") }
            ?.sortedBy { it.lastModified() }
            ?: return
        var total = files.sumOf { it.length() }
        var count = files.size
        for (file in files) {
            if (count <= MAX_ENTRIES && total <= MAX_TOTAL_BYTES) break
            val length = file.length()
            if (file.delete()) {
                count--
                total -= length
            }
        }
    }
}

/** Operation-specific backup/restore logic around [LyricsBackupStore]. */
object LyricsBackupManager {
    private const val TAG = "LyricsBackupManager"
    const val SINGLE_BATCH_PREFIX = "single-"

    /** Batch id prefix for automatic snapshots taken before a restore overwrites something. */
    const val RESTORE_SAFETY_PREFIX = "restore-"

    /** Batch id prefix for "embed existing .lrc files" conversion runs. */
    const val CONVERSION_BATCH_PREFIX = "convert-"

    private val EMPTY_HASH = LyricsBackupStore.sha256("")

    /**
     * Captures the current destination lyrics of [songPath] and prepares a backup for the upcoming
     * write of [writtenContent]. Call [LyricsBackupStore.commit] after the write succeeds, or
     * [LyricsBackupStore.discard] if it fails.
     *
     * @return the pending backup id, or null if backup is disabled or could not be prepared.
     */
    suspend fun prepareForSave(
        context: Context,
        batchId: String,
        songPath: String,
        songTitle: String?,
        artist: String?,
        mode: LyricsBackupMode,
        writtenContent: String,
    ): String? {
        val previous = runCatching {
            when (mode) {
                LyricsBackupMode.LRC -> {
                    val file = songPath.toLrcFile()
                    if (file != null && file.exists()) file.readText() else null
                }
                LyricsBackupMode.EMBEDDED -> readEmbeddedLyrics(context, songPath)
            }
        }.onFailure { Log.e(TAG, "Reading existing lyrics failed for $songPath: ${it.message}") }
            .getOrNull()

        val exists = when (mode) {
            LyricsBackupMode.LRC -> songPath.toLrcFile()?.exists() == true
            LyricsBackupMode.EMBEDDED -> previous != null
        }
        val action = if (exists) LyricsBackupAction.REPLACED else LyricsBackupAction.CREATED
        val entry = LyricsBackupEntry(
            id = UUID.randomUUID().toString(),
            batchId = batchId,
            createdAt = System.currentTimeMillis(),
            songPath = songPath,
            songTitle = songTitle,
            artist = artist,
            mode = mode,
            action = action,
            previousContent = if (action == LyricsBackupAction.REPLACED) previous else null,
            writtenHash = LyricsBackupStore.sha256(writtenContent),
        )
        return if (LyricsBackupStore.prepare(context, entry)) entry.id else null
    }

    /**
     * Backs up [previousEmbedded] (already read strictly by the caller) before writing the
     * embedded lyrics [writtenContent]. Avoids a second metadata read deciding whether this is
     * an overwrite or a new tag.
     */
    suspend fun prepareEmbeddedWrite(
        context: Context,
        batchId: String,
        songPath: String,
        songTitle: String?,
        artist: String?,
        previousEmbedded: String?,
        writtenContent: String,
    ): String? {
        val action = if (previousEmbedded != null) {
            LyricsBackupAction.REPLACED
        } else {
            LyricsBackupAction.CREATED
        }
        val entry = LyricsBackupEntry(
            id = UUID.randomUUID().toString(),
            batchId = batchId,
            createdAt = System.currentTimeMillis(),
            songPath = songPath,
            songTitle = songTitle,
            artist = artist,
            mode = LyricsBackupMode.EMBEDDED,
            action = action,
            previousContent = if (action == LyricsBackupAction.REPLACED) previousEmbedded else null,
            writtenHash = LyricsBackupStore.sha256(writtenContent),
        )
        return if (LyricsBackupStore.prepare(context, entry)) entry.id else null
    }

    /**
     * Records a `.lrc` file that is about to be removed after its text was embedded. Restoring
     * this entry recreates the old `.lrc`; if a new `.lrc` appeared since, restore asks first.
     */
    suspend fun prepareLrcDeletion(
        context: Context,
        batchId: String,
        songPath: String,
        songTitle: String?,
        artist: String?,
        lrcContent: String,
    ): String? {
        val entry = LyricsBackupEntry(
            id = UUID.randomUUID().toString(),
            batchId = batchId,
            createdAt = System.currentTimeMillis(),
            songPath = songPath,
            songTitle = songTitle,
            artist = artist,
            mode = LyricsBackupMode.LRC,
            action = LyricsBackupAction.REPLACED,
            previousContent = lrcContent,
            writtenHash = EMPTY_HASH,
            lrcDeleted = true,
        )
        return if (LyricsBackupStore.prepare(context, entry)) entry.id else null
    }

    /** Reads the first non-blank embedded `LYRICS` value, or null if there is none. */
    fun readEmbeddedLyrics(context: Context, filePath: String): String? {
        val fd = getFileDescriptorFromPath(context, filePath, "r") ?: return null
        return try {
            val metadata = TagLib.getMetadata(fd.dup().detachFd(), false) ?: return null
            metadata.propertyMap["LYRICS"]?.firstOrNull { it.isNotBlank() }
        } finally {
            runCatching { fd.close() }
        }
    }

    private fun writeEmbeddedLyrics(context: Context, filePath: String, lyrics: String?): Boolean {
        val fd = getFileDescriptorFromPath(context, filePath, "w") ?: return false
        return try {
            val metadata = TagLib.getMetadata(fd.dup().detachFd(), false) ?: return false
            val properties = metadata.propertyMap
            if (lyrics == null) {
                properties.remove("LYRICS")
            } else {
                properties.put("LYRICS", arrayOf(lyrics))
            }
            TagLib.savePropertyMap(fd.dup().detachFd(), properties)
            true
        } finally {
            runCatching { fd.close() }
        }
    }

    private fun currentContent(context: Context, entry: LyricsBackupEntry): String? {
        return when (entry.mode) {
            LyricsBackupMode.LRC -> {
                val file = entry.songPath.toLrcFile() ?: return null
                if (file.exists()) file.readText() else null
            }
            LyricsBackupMode.EMBEDDED -> readEmbeddedLyrics(context, entry.songPath)
        }
    }

    /**
     * Saves what is on disk right now so a restore can itself be undone. This is deliberately
     * independent of the "backup before overwrite" setting: restore must never be a one-way door.
     */
    private suspend fun saveSafetyCopy(
        context: Context,
        entry: LyricsBackupEntry,
        current: String?,
        batchId: String,
    ): Boolean {
        val action = if (current == null) {
            LyricsBackupAction.CREATED
        } else {
            LyricsBackupAction.REPLACED
        }
        val copy = LyricsBackupEntry(
            id = UUID.randomUUID().toString(),
            batchId = batchId,
            createdAt = System.currentTimeMillis(),
            songPath = entry.songPath,
            songTitle = entry.songTitle,
            artist = entry.artist,
            mode = entry.mode,
            action = action,
            previousContent = if (action == LyricsBackupAction.REPLACED) current else null,
            writtenHash = LyricsBackupStore.sha256(current ?: ""),
        )
        if (!LyricsBackupStore.prepare(context, copy)) return false
        val committed = LyricsBackupStore.commit(context, copy.id)
        if (!committed) LyricsBackupStore.discard(context, copy.id)
        return committed
    }

    /**
     * Restores one song (or removes lyrics a batch created). If the song changed since the batch,
     * returns [RestoreOutcome.CHANGED] without touching it unless [force] is true. Before any
     * lyrics are changed, the current content is saved as a restore-safety backup.
     */
    suspend fun restoreEntry(
        context: Context,
        entry: LyricsBackupEntry,
        force: Boolean = false,
        safetyBatchId: String? = null,
    ): RestoreOutcome = withContext(Dispatchers.IO) {
        try {
            if (!File(entry.songPath).exists()) {
                return@withContext RestoreOutcome.MISSING
            }

            val currentResult = runCatching { currentContent(context, entry) }
            if (currentResult.isFailure) {
                Log.e(TAG, "Could not read current lyrics for ${entry.songPath}: ${currentResult.exceptionOrNull()?.message}")
                return@withContext RestoreOutcome.ERROR
            }
            val current = currentResult.getOrNull()
            val currentHash = current?.let(LyricsBackupStore::sha256)
            // A CREATED safety copy with an empty hash represents "there were no lyrics here".
            // Treat that as unchanged so undoing a restore does not need a second confirmation.
            val unchanged = when {
                entry.lrcDeleted -> currentHash == null
                entry.action == LyricsBackupAction.CREATED && entry.writtenHash == EMPTY_HASH -> true
                else -> currentHash == entry.writtenHash
            }
            val safetyBatch = safetyBatchId
                ?: "$RESTORE_SAFETY_PREFIX${UUID.randomUUID()}"

            if (entry.action == LyricsBackupAction.CREATED) {
                // Batch created lyrics that did not exist before; reverting removes them.
                if (currentHash == null) {
                    LyricsBackupStore.delete(context, listOf(entry.id))
                    return@withContext RestoreOutcome.RESTORED
                }
                if (!unchanged && !force) return@withContext RestoreOutcome.CHANGED
                if (!saveSafetyCopy(context, entry, current, safetyBatch)) {
                    Log.e(TAG, "Could not save safety backup before restoring ${entry.songPath}")
                    return@withContext RestoreOutcome.ERROR
                }
                val removed = when (entry.mode) {
                    LyricsBackupMode.LRC -> {
                        val file = entry.songPath.toLrcFile()
                        file == null || !file.exists() || file.delete()
                    }
                    LyricsBackupMode.EMBEDDED -> writeEmbeddedLyrics(context, entry.songPath, null)
                }
                if (!removed) return@withContext RestoreOutcome.ERROR
                LyricsBackupStore.delete(context, listOf(entry.id))
                return@withContext RestoreOutcome.RESTORED
            }

            // Replaced: put the previous text back.
            if (!unchanged && !force) return@withContext RestoreOutcome.CHANGED
            val previous = entry.previousContent ?: ""

            // Already equal to the old text: nothing to write, and no safety copy is needed.
            if (currentHash == LyricsBackupStore.sha256(previous)) {
                LyricsBackupStore.delete(context, listOf(entry.id))
                return@withContext RestoreOutcome.RESTORED
            }

            if (!saveSafetyCopy(context, entry, current, safetyBatch)) {
                Log.e(TAG, "Could not save safety backup before restoring ${entry.songPath}")
                return@withContext RestoreOutcome.ERROR
            }

            val restored = when (entry.mode) {
                LyricsBackupMode.LRC -> {
                    val target = entry.songPath.toLrcFile()
                    if (target == null) {
                        false
                    } else {
                        runCatching {
                            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
                            val temp = File(target.parentFile, target.name + ".restore.tmp")
                            temp.writeText(previous)
                            if (!temp.renameTo(target)) {
                                target.writeText(previous)
                                temp.delete()
                            }
                            true
                        }.getOrElse {
                            Log.e(TAG, "Restoring .lrc failed for ${entry.songPath}: ${it.message}")
                            false
                        }
                    }
                }
                LyricsBackupMode.EMBEDDED -> writeEmbeddedLyrics(context, entry.songPath, previous)
            }
            if (!restored) return@withContext RestoreOutcome.ERROR
            LyricsBackupStore.delete(context, listOf(entry.id))
            RestoreOutcome.RESTORED
        } catch (e: Exception) {
            Log.e(TAG, "Restore failed for ${entry.songPath}: ${e.message}")
            RestoreOutcome.ERROR
        }
    }

    suspend fun restoreEntries(
        context: Context,
        entries: List<LyricsBackupEntry>,
        force: Boolean = false,
    ): RestoreReport {
        var restored = 0
        var changed = 0
        var missing = 0
        var failed = 0
        val changedEntries = mutableListOf<LyricsBackupEntry>()
        val safetyBatchId = "$RESTORE_SAFETY_PREFIX${UUID.randomUUID()}"
        entries.forEach { entry ->
            when (restoreEntry(context, entry, force, safetyBatchId)) {
                RestoreOutcome.RESTORED -> restored++
                RestoreOutcome.CHANGED -> {
                    changed++
                    changedEntries += entry
                }
                RestoreOutcome.MISSING -> missing++
                RestoreOutcome.ERROR -> failed++
            }
        }
        return RestoreReport(restored, changed, missing, failed, changedEntries)
    }
}
