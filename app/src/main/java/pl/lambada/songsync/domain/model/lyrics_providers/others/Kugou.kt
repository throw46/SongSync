package pl.lambada.songsync.domain.model.lyrics_providers.others

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class KugouSearchResponse(
    val status: Int = 0,
    val data: KugouSearchData? = null
)

@Serializable
data class KugouSearchData(
    val info: List<KugouSongInfo> = emptyList()
)

@Serializable
data class KugouSongInfo(
    val hash: String? = null,
    @SerialName("album_audio_id") val albumAudioId: Long? = null,
    val songname: String? = null,
    val singername: String? = null,
    @SerialName("album_name") val albumName: String? = null,
    val duration: Int? = null
)

@Serializable
data class KugouKrcsResponse(
    val status: Int = 0,
    val candidates: List<KugouKrcsCandidate>? = null
)

@Serializable
data class KugouKrcsCandidate(
    val id: String? = null,
    val accesskey: String? = null,
    val krctype: Int? = null,
    val singer: String? = null,
    val song: String? = null
)

@Serializable
data class KugouLyricsDownloadResponse(
    val status: Int = 0,
    val content: String? = null,
    val fmt: String? = null
)
