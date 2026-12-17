package pl.lambada.songsync.util

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import pl.lambada.songsync.domain.model.SongInfo
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Small persistent cache for provider searches and fetched lyrics.
 *
 * Search results are keyed by provider + normalized query (+ retry offset) and store the provider's
 * [SongInfo] (track ids/handles); lyrics are keyed by provider + track identity + formatting flags.
 * Both live in memory (LRU) and are written to `filesDir/lyrics_cache.json` (not `cacheDir`, which the
 * app clears on every launch) with a short debounce, so batch downloads do not rewrite the file per song.
 *
 * Call [init] once per process before the first lookup.
 */
object LyricsCache {
    private const val VERSION = 1
    private const val FILE_NAME = "lyrics_cache.json"
    private const val MAX_SEARCH_ENTRIES = 300
    private const val MAX_LYRICS_ENTRIES = 250
    private const val MAX_FILE_BYTES = 8L * 1024 * 1024
    private const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
    private const val SAVE_DEBOUNCE_MS = 1_500L

    data class Stats(val searches: Int, val lyrics: Int)

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val whitespace = Regex("\\s+")

    private val searchEntries =
        object : LinkedHashMap<String, SearchRecord>(64, 0.75f, true) {}
    private val lyricsEntries =
        object : LinkedHashMap<String, LyricsRecord>(64, 0.75f, true) {}

    private var file: File? = null
    private val saveScheduled = AtomicBoolean(false)
    private val saver = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lyrics-cache-save").apply { isDaemon = true }
    }

    fun init(context: Context) {
        if (file != null) return
        synchronized(lock) {
            if (file != null) return
            val cacheFile = File(context.applicationContext.filesDir, FILE_NAME)
            file = cacheFile
            loadLocked(cacheFile)
        }
    }

    fun getSong(key: String): SongInfo? = synchronized(lock) {
        val record = searchEntries[key] ?: return null
        if (isExpired(record.at)) {
            searchEntries.remove(key)
            return null
        }
        record.song
    }

    fun putSong(key: String, song: SongInfo) {
        synchronized(lock) {
            searchEntries[key] = SearchRecord(key, song, System.currentTimeMillis())
            trimLocked(searchEntries, MAX_SEARCH_ENTRIES)
        }
        scheduleSave()
    }

    fun getLyrics(key: String): String? = synchronized(lock) {
        val record = lyricsEntries[key] ?: return null
        if (isExpired(record.at)) {
            lyricsEntries.remove(key)
            return null
        }
        record.lyrics
    }

    fun putLyrics(key: String, lyrics: String) {
        synchronized(lock) {
            lyricsEntries[key] = LyricsRecord(key, lyrics, System.currentTimeMillis())
            trimLocked(lyricsEntries, MAX_LYRICS_ENTRIES)
        }
        scheduleSave()
    }

    fun clear() {
        synchronized(lock) {
            searchEntries.clear()
            lyricsEntries.clear()
        }
        scheduleSave()
    }

    fun stats(): Stats = synchronized(lock) {
        Stats(searchEntries.size, lyricsEntries.size)
    }

    fun clearSearchCache() {
        synchronized(lock) { searchEntries.clear() }
        scheduleSave()
    }

    fun clearLyricsCache() {
        synchronized(lock) { lyricsEntries.clear() }
        scheduleSave()
    }

    // --- keys ---

    /** Search result key: one entry per provider, query and retry offset. */
    fun searchKey(provider: Providers, query: SongInfo, offset: Int): String =
        "q|${provider.name}|${normalize(query.songName)}|${normalize(query.artistName)}" +
            "|d=${query.durationMs ?: 0}|$offset"

    /**
     * Lyrics key. Uses the provider's own track handle when it has one, otherwise title/artist/duration,
     * and always includes the formatting flags because they change the produced LRC.
     */
    fun lyricsKey(
        provider: Providers,
        song: SongInfo?,
        title: String?,
        artist: String?,
        durationMs: Long?,
        includeTranslation: Boolean,
        includeRomanization: Boolean,
        multiPersonWordByWord: Boolean,
    ): String {
        val identity = when (provider) {
            Providers.LRCLIB -> "id=${song?.lrcLibID}"
            Providers.NETEASE -> "id=${song?.neteaseID}"
            Providers.APPLE -> "id=${song?.appleID}"
            Providers.QQMUSIC -> "mid=${song?.qqSongMid}"
            Providers.KUGOU -> "hash=${song?.kugouHash}"
            else -> "t=${normalize(title ?: song?.songName)}" +
                "|a=${normalize(artist ?: song?.artistName)}" +
                "|d=${durationMs ?: song?.durationMs ?: 0}"
        }
        return "l|${provider.name}|$identity" +
            "|tr=${includeTranslation.one()}" +
            "|rm=${includeRomanization.one()}" +
            "|mp=${multiPersonWordByWord.one()}"
    }

    private fun Boolean.one() = if (this) 1 else 0

    private fun normalize(value: String?): String =
        value.orEmpty().lowercase().replace(whitespace, " ").trim()

    // --- persistence ---

    private fun isExpired(at: Long): Boolean {
        val age = System.currentTimeMillis() - at
        return age < 0 || age > MAX_AGE_MS
    }

    private fun <T> trimLocked(map: LinkedHashMap<String, T>, max: Int) {
        if (map.size <= max) return
        val iterator = map.keys.iterator()
        while (map.size > max && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    private fun loadLocked(cacheFile: File) {
        if (!cacheFile.exists()) return
        if (cacheFile.length() > MAX_FILE_BYTES) {
            cacheFile.delete()
            return
        }
        val disk = runCatching {
            json.decodeFromString(DiskCache.serializer(), cacheFile.readText())
        }.getOrNull() ?: return
        if (disk.version != VERSION) return
        disk.search.filterNot { isExpired(it.at) }.forEach { searchEntries[it.key] = it }
        disk.lyrics.filterNot { isExpired(it.at) }.forEach { lyricsEntries[it.key] = it }
        trimLocked(searchEntries, MAX_SEARCH_ENTRIES)
        trimLocked(lyricsEntries, MAX_LYRICS_ENTRIES)
    }

    private fun scheduleSave() {
        if (file == null) return
        if (!saveScheduled.compareAndSet(false, true)) return
        saver.execute {
            try {
                Thread.sleep(SAVE_DEBOUNCE_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            saveScheduled.set(false)
            save()
        }
    }

    private fun save() {
        val cacheFile = file ?: return
        val snapshot = synchronized(lock) {
            DiskCache(
                version = VERSION,
                search = searchEntries.values.toList(),
                lyrics = lyricsEntries.values.toList(),
            )
        }
        runCatching {
            val tmp = File(cacheFile.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(json.encodeToString(DiskCache.serializer(), snapshot))
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.delete()
                tmp.renameTo(cacheFile)
            }
        }
    }

    @Serializable
    private data class DiskCache(
        val version: Int,
        val search: List<SearchRecord>,
        val lyrics: List<LyricsRecord>,
    )

    @Serializable
    private data class SearchRecord(
        val key: String,
        val song: SongInfo,
        val at: Long,
    )

    @Serializable
    private data class LyricsRecord(
        val key: String,
        val lyrics: String,
        val at: Long,
    )
}
