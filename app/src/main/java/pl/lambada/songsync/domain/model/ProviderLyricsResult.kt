package pl.lambada.songsync.domain.model

import pl.lambada.songsync.util.Providers

/**
 * Outcome of checking one lyric provider in "All providers" mode.
 *
 * - [pending] — the provider is still being queried.
 * - [hasLyrics] — the provider matched a song and returned timed lyrics.
 * - [songInfo] non-null with no lyrics — the song matched but the provider has no timed lyrics.
 * - [error] non-null — no match, timeout, or a failed request (shown to the user).
 */
data class ProviderLyricsResult(
    val provider: Providers,
    val songInfo: SongInfo? = null,
    val lyrics: String? = null,
    val error: String? = null,
    val pending: Boolean = false,
) {
    val hasLyrics: Boolean get() = !lyrics.isNullOrBlank()
}
