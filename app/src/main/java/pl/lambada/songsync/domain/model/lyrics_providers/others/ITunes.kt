package pl.lambada.songsync.domain.model.lyrics_providers.others

import kotlinx.serialization.Serializable

/**
 * iTunes Search API response (`https://itunes.apple.com/search?entity=song`). Unlike the Apple Music web API it
 * needs no bearer token, so song lookup cannot break when Apple rotates (or stops honoring) the web-player token.
 */
@Serializable
data class ITunesSearchResponse(
    val resultCount: Int = 0,
    val results: List<ITunesSong> = emptyList()
)

@Serializable
data class ITunesSong(
    val trackId: Long? = null,
    val trackName: String? = null,
    val artistName: String? = null,
    val collectionName: String? = null,
    val artworkUrl100: String? = null,
    val trackViewUrl: String? = null,
    val trackTimeMillis: Long? = null
)
