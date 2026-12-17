package pl.lambada.songsync.data.remote.lyrics_providers.others

import android.util.Base64
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.domain.model.lyrics_providers.others.KugouKrcsResponse
import pl.lambada.songsync.domain.model.lyrics_providers.others.KugouLyricsDownloadResponse
import pl.lambada.songsync.domain.model.lyrics_providers.others.KugouSearchResponse
import pl.lambada.songsync.util.EmptyQueryException
import pl.lambada.songsync.util.TrackCandidate
import pl.lambada.songsync.util.TrackMatcher
import pl.lambada.songsync.util.networking.Ktor.client
import pl.lambada.songsync.util.networking.Ktor.json

/**
 * Kugou: public song search on `mobiles.kugou.com`, then its keyless KRC lyric service
 * (`krcs.kugou.com/search` + `lyrics.kugou.com/download`), which answers with standard LRC.
 */
class KugouAPI {

    /**
     * Searches Kugou for [query] and returns the [offset]-th hit as a [SongInfo] carrying the Kugou hash and
     * album audio id needed to fetch its lyrics.
     */
    suspend fun getSongInfo(query: SongInfo, offset: Int = 0): SongInfo? {
        val search = "${query.songName.orEmpty()} ${query.artistName.orEmpty()}".trim()
        if (search.isBlank()) throw EmptyQueryException()

        val response = client.get("$API/search/song") {
            parameter("format", "json")
            parameter("keyword", search)
            parameter("page", 1)
            parameter("pagesize", (offset + 10).coerceAtMost(50))
            parameter("showtype", 1)
        }
        if (response.status.value !in 200..299) return null

        val body = response.bodyAsText(Charsets.UTF_8)
        val result = runCatching { json.decodeFromString<KugouSearchResponse>(body) }.getOrNull() ?: return null
        val candidates = result.data?.info.orEmpty().mapNotNull { song ->
            val title = song.songname?.takeIf { it.isNotBlank() } ?: query.songName ?: return@mapNotNull null
            val hash = song.hash?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = song.singername ?: query.artistName
            val durationMs = song.duration?.let { it * 1000L }

            TrackCandidate(
                value = SongInfo(
                    songName = title,
                    artistName = artist,
                    durationMs = durationMs,
                    kugouHash = hash,
                    kugouAlbumAudioId = song.albumAudioId
                ),
                title = title,
                artist = artist,
                durationMs = durationMs
            )
        }
        return TrackMatcher.rank(query, candidates).getOrNull(offset)
    }

    /**
     * Looks up the KRC candidates for the stored Kugou track, downloads the line-synced LRC and decodes it.
     * Returns null when Kugou has no timed lyrics for the track.
     */
    suspend fun getSyncedLyrics(hash: String?, albumAudioId: Long?, durationSec: Int? = null): String? {
        if (hash.isNullOrBlank()) return null

        val searchResponse = client.get("$KRC/search") {
            parameter("ver", 1)
            parameter("man", "yes")
            parameter("client", "mobi")
            parameter("keyword", "")
            if (durationSec != null && durationSec > 0) parameter("duration", durationSec)
            parameter("hash", hash)
            albumAudioId?.let { parameter("album_audio_id", it) }
            parameter("page", 1)
            parameter("pagesize", 3)
        }
        if (searchResponse.status.value !in 200..299) return null
        val searchBody = searchResponse.bodyAsText(Charsets.UTF_8)
        val candidates = runCatching {
            json.decodeFromString<KugouKrcsResponse>(searchBody)
        }.getOrNull()?.candidates.orEmpty()
        // krctype 1 = lyric, 2 = translation; prefer the lyric entry.
        val candidate = candidates.firstOrNull { it.krctype == 1 && it.id != null && it.accesskey != null }
            ?: candidates.firstOrNull { it.id != null && it.accesskey != null }
            ?: return null

        val downloadResponse = client.get("$LYRICS/download") {
            parameter("ver", 1)
            parameter("client", "pc")
            parameter("id", candidate.id)
            parameter("accesskey", candidate.accesskey)
            parameter("fmt", "lrc")
            parameter("charset", "utf8")
        }
        if (downloadResponse.status.value !in 200..299) return null
        val downloadBody = downloadResponse.bodyAsText(Charsets.UTF_8)
        val downloaded = runCatching {
            json.decodeFromString<KugouLyricsDownloadResponse>(downloadBody)
        }.getOrNull() ?: return null
        if (downloaded.status != 200) return null
        val content = downloaded.content?.takeIf { it.isNotBlank() } ?: return null

        val lyrics = runCatching {
            val bytes = Base64.decode(content, Base64.DEFAULT)
            String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        }.getOrNull() ?: return null

        return lyrics.takeIf { it.isNotBlank() }
    }

    companion object {
        private const val API = "https://mobiles.kugou.com/api/v3"
        private const val KRC = "https://krcs.kugou.com"
        private const val LYRICS = "https://lyrics.kugou.com"
    }
}
