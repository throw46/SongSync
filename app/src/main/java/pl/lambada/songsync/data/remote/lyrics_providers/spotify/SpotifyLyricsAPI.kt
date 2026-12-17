package pl.lambada.songsync.data.remote.lyrics_providers.spotify

import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import pl.lambada.songsync.data.remote.lyrics_providers.others.BetterLyricsAPI
import pl.lambada.songsync.data.remote.lyrics_providers.others.LyricsPlusAPI
import pl.lambada.songsync.util.networking.Ktor.client
import pl.lambada.songsync.util.networking.Ktor.json
import java.net.UnknownHostException

/**
 * Spotify's own timed lyrics are no longer served to anonymous web-player sessions (the lyrics query answers
 * "Lyrics content is not available with your offer"), so a track found on Spotify is resolved against
 * keyless lyric catalogues, in order of precision:
 *  1. LRCLib exact lookup (title + artist + duration),
 *  2. BetterLyrics / lrc.red (word-by-word TTML),
 *  3. LyricsPlus (word-by-word / line-synced),
 *  4. LRCLib loose search.
 */
class SpotifyLyricsAPI {

    @Serializable
    private data class LrcLibResult(
        val trackName: String? = null,
        val artistName: String? = null,
        val duration: Double? = null,
        val syncedLyrics: String? = null
    )

    suspend fun getSyncedLyrics(
        title: String,
        artist: String,
        durationMs: Long? = null,
        multiPersonWordByWord: Boolean = false
    ): String? {
        if (title.isBlank() || artist.isBlank()) return null
        val durationSec = durationMs?.let { (it / 1000).toInt() }?.takeIf { it > 0 }

        return attempt { lrcLibExact(title, artist, durationSec) }
            ?: attempt { BetterLyricsAPI().getSyncedLyrics(title, artist, durationSec, multiPersonWordByWord) }
            ?: attempt { LyricsPlusAPI().getSyncedLyrics(title, artist, durationSec, multiPersonWordByWord) }
            ?: attempt { lrcLibSearch(title, artist) }
    }

    /** A provider failing (bad payload, revocation, timeout) must not abort the fallback chain; offline does. */
    private suspend fun attempt(block: suspend () -> String?): String? = try {
        block()?.takeIf { it.isNotBlank() }
    } catch (e: UnknownHostException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun lrcLibExact(title: String, artist: String, durationSec: Int?): String? {
        if (durationSec == null) return null
        val response = client.get("https://lrclib.net/api/get") {
            parameter("track_name", title)
            parameter("artist_name", artist)
            parameter("duration", durationSec)
        }
        if (response.status.value !in 200..299) return null
        val body = response.bodyAsText(Charsets.UTF_8)
        return json.decodeFromString<LrcLibResult>(body).syncedLyrics?.takeIf { it.isNotBlank() }
    }

    private suspend fun lrcLibSearch(title: String, artist: String): String? {
        val response = client.get("https://lrclib.net/api/search") {
            parameter("track_name", title)
            parameter("artist_name", artist)
        }
        if (response.status.value !in 200..299) return null
        val body = response.bodyAsText(Charsets.UTF_8)
        val results = json.decodeFromString<List<LrcLibResult>>(body)
        val synced = results.filter { !it.syncedLyrics.isNullOrBlank() }
        val sameTitle = synced.firstOrNull { it.trackName.equals(title, ignoreCase = true) }
        return (sameTitle ?: synced.firstOrNull())?.syncedLyrics
    }
}
