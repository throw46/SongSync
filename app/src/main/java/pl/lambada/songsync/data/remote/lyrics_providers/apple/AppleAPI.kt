package pl.lambada.songsync.data.remote.lyrics_providers.apple

import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.delay
import pl.lambada.songsync.data.remote.PaxMusicHelper
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.domain.model.lyrics_providers.others.ITunesSearchResponse
import pl.lambada.songsync.util.EmptyQueryException
import pl.lambada.songsync.util.TrackCandidate
import pl.lambada.songsync.util.TrackMatcher
import pl.lambada.songsync.util.networking.Ktor.client
import pl.lambada.songsync.util.networking.Ktor.json

class AppleAPI {
    private val lyricsBaseURL = "https://lyrics.paxsenix.org/"
    private val searchURL = "https://itunes.apple.com/search"

    /**
     * Searches for song information using the song name and artist name.
     *
     * Uses the public iTunes Search API (no bearer token). The previous Apple Music web API path depended on
     * [AppleTokenManager], whose token extraction broke and made every Apple search fail.
     *
     * @param query The SongInfo object with songName and artistName fields filled.
     * @param offset The offset used for trying to find a better match.
     * @return Search result as a SongInfo object.
     */
    suspend fun getSongInfo(query: SongInfo, offset: Int = 0): SongInfo? {
        val search = "${query.songName.orEmpty()} ${query.artistName.orEmpty()}".trim()
        if (search.isBlank()) throw EmptyQueryException()

        val response = client.get(searchURL) {
            parameter("term", search)
            parameter("entity", "song")
            parameter("limit", (offset + 10).coerceAtMost(50))
            parameter("country", "US")
        }
        if (response.status.value !in 200..299) return null

        val responseBody = response.bodyAsText(Charsets.UTF_8)
        val result = runCatching {
            json.decodeFromString<ITunesSearchResponse>(responseBody)
        }.getOrNull() ?: return null

        val candidates = result.results.mapNotNull { song ->
            val name = song.trackName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = song.artistName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val appleId = song.trackId ?: return@mapNotNull null

            TrackCandidate(
                value = SongInfo(
                    songName = name,
                    artistName = artist,
                    songLink = song.trackViewUrl,
                    albumCoverLink = song.artworkUrl100?.replace("100x100", "300x300"),
                    appleID = appleId,
                    durationMs = song.trackTimeMillis
                ),
                title = name,
                artist = artist,
                durationMs = song.trackTimeMillis
            )
        }
        return TrackMatcher.rank(query, candidates).getOrNull(offset)
    }

    /**
     * Gets synced lyrics using the iTunes track ID and returns them formatted as LRC. Retries once on a
     * transient failure/empty answer from the lyrics endpoint.
     */
    suspend fun getSyncedLyrics(id: Long, multiPersonWordByWord: Boolean): String? {
        if (id <= 0) return null
        repeat(2) { attempt ->
            val body = runCatching {
                val response = client.get(lyricsBaseURL + "apple-music/lyrics?id=$id")
                if (response.status.value !in 200..299) return@runCatching null
                response.bodyAsText(Charsets.UTF_8).takeIf { it.isNotBlank() }
            }.getOrNull()
            if (body != null) {
                val formatted = runCatching {
                    PaxMusicHelper().formatWordByWordLyrics(body, multiPersonWordByWord)
                }.getOrNull()
                if (!formatted.isNullOrBlank()) return formatted
            }
            if (attempt == 0) delay(500)
        }
        return null
    }
}
