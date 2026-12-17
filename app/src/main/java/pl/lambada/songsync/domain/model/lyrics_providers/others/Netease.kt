package pl.lambada.songsync.domain.model.lyrics_providers.others

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class NeteaseResponse(
    val result: NeteaseResult,
    val code: Int
)

@Serializable
data class NeteaseResult(
    val songs: List<NeteaseSong>,
    val songCount: Int
)

@Serializable
data class NeteaseSong(
    val name: String,
    val id: Long,
    val artists: List<NeteaseArtist>,
    val duration: Long? = null,
    /** Older search endpoints return `dt` instead of `duration` (both milliseconds). */
    @SerialName("dt") val dt: Long? = null,
)

@Serializable
data class NeteaseArtist(
    val name: String
)

@Serializable
data class NeteaseLyricsResponse(
    val lrc: NeteaseLyrics,
    val tlyric: NeteaseLyrics?,
    val romalrc: NeteaseLyrics?,
    val code: Int
)

@Serializable
data class NeteaseLyrics(
    val lyric: String
)
