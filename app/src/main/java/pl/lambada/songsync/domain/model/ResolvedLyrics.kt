package pl.lambada.songsync.domain.model

import pl.lambada.songsync.util.Providers

/**
 * A provider that actually produced lyrics for a query, together with the matched track and the LRC.
 * Returned by the fallback resolver, so the UI can show which provider supplied the lyrics.
 */
data class ResolvedLyrics(
    val provider: Providers,
    val songInfo: SongInfo,
    val lyrics: String,
)
