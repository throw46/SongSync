package pl.lambada.songsync.data.remote.lyrics_providers.others

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.domain.model.lyrics_providers.others.QQMusicSearchResponse
import pl.lambada.songsync.util.EmptyQueryException
import pl.lambada.songsync.util.TrackCandidate
import pl.lambada.songsync.util.TrackMatcher
import pl.lambada.songsync.util.networking.Ktor.client
import pl.lambada.songsync.util.networking.Ktor.json

/**
 * QQ Music: public song search plus its own `fcg_query_lyric_new.fcg` lyric endpoint (keyless, `nobase64=1`
 * returns plain LRC). The previous Paxsenix third-party proxy is no longer used.
 */
class QQMusicAPI {
    private val searchURL = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp"
    private val lyricsURL = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg"

    private val reqHeaders = mapOf(
        "Referer" to "https://y.qq.com/",
        "Accept" to "application/json"
    )

    @Serializable
    private data class QQMusicLyricResponse(
        val retcode: Int = -1,
        val lyric: String? = null,
        val trans: String? = null
    )

    /**
     * Searches for synced lyrics using the song name and artist name.
     * @param query The SongInfo object with songName and artistName fields filled.
     * @return Search result as a SongInfo object.
     */
    suspend fun getSongInfo(query: SongInfo, offset: Int = 0): SongInfo? {
        val search = "${query.songName.orEmpty()} ${query.artistName.orEmpty()}".trim()
        if (search.isBlank()) throw EmptyQueryException()

        val response = client.get(searchURL) {
            reqHeaders.forEach { header(it.key, it.value) }
            parameter("format", "json")
            parameter("inCharset", "utf8")
            parameter("outCharset", "utf8")
            parameter("platform", "yqq.json")
            parameter("new_json", 1)
            parameter("w", search)
        }
        if (response.status.value !in 200..299) return null

        val responseBody = response.bodyAsText(Charsets.UTF_8)
        val result = runCatching { json.decodeFromString<QQMusicSearchResponse>(responseBody) }.getOrNull()
            ?: return null
        val candidates = result.data.song.list.map { song ->
            val artists = song.singer.joinToString(", ") { it.name }
            val durationMs = song.interval?.let { it * 1000L }
            TrackCandidate(
                value = SongInfo(
                    songName = song.title,
                    artistName = artists,
                    qqSongMid = song.mid,
                    durationMs = durationMs
                ),
                title = song.title,
                artist = artists,
                durationMs = durationMs
            )
        }
        return TrackMatcher.rank(query, candidates).getOrNull(offset)
    }

    /**
     * Fetches the line-synced LRC for [songMid] straight from QQ Music. Returns null when QQ has no timed
     * lyrics for the track.
     */
    suspend fun getSyncedLyrics(songMid: String?, multiPersonWordByWord: Boolean = false): String? {
        if (songMid.isNullOrBlank()) return null

        val response = client.get(lyricsURL) {
            reqHeaders.forEach { header(it.key, it.value) }
            parameter("songmid", songMid)
            parameter("format", "json")
            parameter("nobase64", 1)
            parameter("g_tk", 5381)
            parameter("loginUin", 0)
            parameter("hostUin", 0)
            parameter("inCharset", "utf8")
            parameter("outCharset", "utf-8")
            parameter("platform", "yqq.json")
            parameter("needNewCode", 0)
        }
        if (response.status.value !in 200..299) return null

        val responseBody = response.bodyAsText(Charsets.UTF_8)
        val result = runCatching { json.decodeFromString<QQMusicLyricResponse>(responseBody) }.getOrNull()
            ?: return null
        if (result.retcode != 0) return null

        val lyric = decodeHtmlEntities(result.lyric.orEmpty()).trim()
        return lyric.takeIf { it.isNotBlank() }
    }

    /** QQ returns some lyrics HTML-escaped (`&apos;` etc.). */
    private fun decodeHtmlEntities(value: String): String {
        if (!value.contains('&')) return value
        return value
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }
}
