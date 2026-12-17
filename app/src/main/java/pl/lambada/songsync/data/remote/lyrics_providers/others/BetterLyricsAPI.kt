package pl.lambada.songsync.data.remote.lyrics_providers.others

import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.util.TtmlLyricsParser
import pl.lambada.songsync.util.networking.Ktor.client
import pl.lambada.songsync.util.networking.Ktor.json

/**
 * BetterLyrics: word-by-word timed lyrics in Apple-style TTML.
 *
 * Primary endpoint is `lyrics-api.boidu.dev/getLyrics` (title/artist/duration query). It only answers for songs
 * someone already requested, so misses fall back to [LrcRedAPI] (lrc.red), the open ISRC-keyed catalogue that
 * backs BetterLyrics. Parsed TTML is converted to the app's word-by-word LRC dialect by [TtmlLyricsParser].
 */
class BetterLyricsAPI {
    @Serializable
    private data class TtmlResponse(val ttml: String? = null)

    /**
     * BetterLyrics is a direct title/artist query, not a paginated search: keep the query as the "found" track so
     * the app can show it and request its lyrics. Returns null past the first attempt (nothing else to page to).
     */
    suspend fun getSongInfo(query: SongInfo, offset: Int = 0): SongInfo? {
        if (offset > 0) return null
        val title = query.songName?.trim().orEmpty()
        val artist = query.artistName?.trim().orEmpty()
        if (title.isBlank() && artist.isBlank()) return null
        return SongInfo(
            songName = title,
            artistName = artist,
            durationMs = query.durationMs
        )
    }

    suspend fun getSyncedLyrics(
        title: String,
        artist: String,
        durationSec: Int? = null,
        multiPersonWordByWord: Boolean = false
    ): String? {
        if (title.isBlank() || artist.isBlank()) return null

        val ttml = fetchBetterLyrics(title, artist, durationSec)
            ?: LrcRedAPI.getTtml(title, artist, durationSec)
            ?: return null

        val lines = TtmlLyricsParser.parse(ttml)
        if (lines.isEmpty()) return null
        return TtmlLyricsParser.toLrc(lines, multiPersonWordByWord)
    }

    private suspend fun fetchBetterLyrics(title: String, artist: String, durationSec: Int?): String? {
        val response = runCatching {
            client.get(BASE_URL) {
                parameter("s", title)
                parameter("a", artist)
                if (durationSec != null && durationSec > 0) parameter("d", durationSec)
            }
        }.getOrNull() ?: return null
        if (response.status.value !in 200..299) return null

        val body = response.bodyAsText(Charsets.UTF_8)
        val ttml = runCatching { json.decodeFromString<TtmlResponse>(body).ttml }.getOrNull()
        return ttml?.takeIf { it.isNotBlank() && !UNTIMED.containsMatchIn(it) }
    }

    companion object {
        private const val BASE_URL = "https://lyrics-api.boidu.dev/getLyrics"
        private val UNTIMED = Regex("""timing="None"""")
    }
}
