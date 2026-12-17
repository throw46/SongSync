package pl.lambada.songsync.data.remote.lyrics_providers

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import pl.lambada.songsync.data.remote.lyrics_providers.apple.AppleAPI
import pl.lambada.songsync.data.remote.lyrics_providers.others.BetterLyricsAPI
import pl.lambada.songsync.data.remote.lyrics_providers.others.KugouAPI
import pl.lambada.songsync.data.remote.lyrics_providers.others.LRCLibAPI
import pl.lambada.songsync.data.remote.lyrics_providers.others.LyricsPlusAPI
import pl.lambada.songsync.data.remote.lyrics_providers.others.NeteaseAPI
import pl.lambada.songsync.data.remote.lyrics_providers.others.QQMusicAPI
import pl.lambada.songsync.data.remote.lyrics_providers.spotify.SpotifyAPI
import pl.lambada.songsync.data.remote.lyrics_providers.spotify.SpotifyLyricsAPI
import pl.lambada.songsync.domain.model.ProviderLyricsResult
import pl.lambada.songsync.domain.model.ResolvedLyrics
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.util.EmptyQueryException
import pl.lambada.songsync.util.InternalErrorException
import pl.lambada.songsync.util.LyricsCache
import pl.lambada.songsync.util.NoTrackFoundException
import pl.lambada.songsync.util.ProviderHealthRegistry
import pl.lambada.songsync.util.Providers
import java.io.FileNotFoundException
import java.net.UnknownHostException

/**
 * Service class for interacting with different lyrics providers.
 *
 * Every provider search/lyrics lookup goes through [LyricsCache], so retries, rotations, batch runs and
 * the "All providers" check reuse recent results instead of re-querying.
 */
class LyricsProviderService {
    private val spotifyAPI = SpotifyAPI()

    // Last track resolved by getSongInfo (carries ids, duration and display metadata)
    private var currentSong: SongInfo? = null

    // Result picked when the selected provider is ALL (used by quick search / batch download).
    private var allProvidersChoice: ProviderLyricsResult? = null

    /**
     * Gets song information (and thereby a provider-specific track handle) for the query.
     * When [provider] is [Providers.ALL] every provider is checked in parallel and the best result
     * (word-by-word preferred) is cached for the following [getSyncedLyrics] call.
     *
     * @param query The SongInfo object with songName and artistName fields filled.
     * @param offset (optional) The offset used for trying to find a better match or searching again.
     * @return The SongInfo object containing the song information.
     */
    @Throws(
        UnknownHostException::class,
        FileNotFoundException::class,
        NoTrackFoundException::class,
        EmptyQueryException::class,
        InternalErrorException::class
    )
    suspend fun getSongInfo(query: SongInfo, offset: Int = 0, provider: Providers): SongInfo? {
        return try {
            val found = when (provider) {
                Providers.ALL -> {
                    val best = bestResultOf(searchAllProviders(query).toList())
                    allProvidersChoice = best
                    best?.songInfo ?: throw NoTrackFoundException()
                }

                else -> {
                    if (ProviderHealthRegistry.isCoolingDown(provider)) throw NoTrackFoundException()
                    val started = SystemClock.elapsedRealtime()
                    try {
                        val song = searchProvider(provider, query, offset)
                        val elapsed = SystemClock.elapsedRealtime() - started
                        if (song == null) {
                            ProviderHealthRegistry.recordNotFound(provider, elapsed)
                            throw NoTrackFoundException()
                        }
                        ProviderHealthRegistry.recordSuccess(provider, elapsed)
                        song
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: NoTrackFoundException) {
                        throw e
                    } catch (e: UnknownHostException) {
                        ProviderHealthRegistry.recordFailure(provider, e, SystemClock.elapsedRealtime() - started)
                        throw e
                    } catch (e: Exception) {
                        ProviderHealthRegistry.recordFailure(provider, e, SystemClock.elapsedRealtime() - started)
                        throw e
                    }
                }
            } ?: throw NoTrackFoundException()
            currentSong = found
            found
        } catch (e: Exception) {
            when (e) {
                is InternalErrorException, is NoTrackFoundException, is EmptyQueryException,
                is UnknownHostException, is CancellationException -> throw e
                else -> throw InternalErrorException(Log.getStackTraceString(e))
            }
        }
    }

    /**
     * Resolves lyrics for [query] without the user having to try providers one by one: the selected
     * [preferred] provider is tried first, then (only if it has no timed lyrics) all remaining providers
     * are queried in parallel and the best result (word-by-word first) is returned.
     *
     * @return the provider that actually supplied the lyrics, its matched track and the LRC, or null.
     */
    suspend fun resolveLyrics(
        query: SongInfo,
        preferred: Providers,
        offset: Int = 0,
        includeTranslation: Boolean = false,
        includeRomanization: Boolean = false,
        multiPersonWordByWord: Boolean = false,
    ): ResolvedLyrics? {
        if (preferred == Providers.ALL) {
            val best = bestResultOf(
                searchAllProviders(
                    query = query,
                    includeTranslationNetEase = includeTranslation,
                    includeRomanizationNetEase = includeRomanization,
                    multiPersonWordByWord = multiPersonWordByWord,
                ).toList()
            )
            allProvidersChoice = best
            return best?.toResolved()
        }

        // 1. The provider the user picked (also serves cache hits instantly).
        val preferredStarted = SystemClock.elapsedRealtime()
        val preferredSong = try {
            getSongInfo(query, offset, preferred)
        } catch (e: UnknownHostException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (preferredSong != null) {
            var lyricsFailed = false
            val lyrics = try {
                lyricsFor(
                    provider = preferred,
                    song = preferredSong,
                    title = preferredSong.songName,
                    artist = preferredSong.artistName,
                    durationMs = preferredSong.durationMs ?: query.durationMs,
                    includeTranslation = includeTranslation,
                    includeRomanization = includeRomanization,
                    multiPersonWordByWord = multiPersonWordByWord,
                )
            } catch (e: UnknownHostException) {
                ProviderHealthRegistry.recordFailure(preferred, e, SystemClock.elapsedRealtime() - preferredStarted)
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lyricsFailed = true
                ProviderHealthRegistry.recordFailure(preferred, e, SystemClock.elapsedRealtime() - preferredStarted)
                null
            }
            val totalElapsed = SystemClock.elapsedRealtime() - preferredStarted
            if (!lyrics.isNullOrBlank()) {
                ProviderHealthRegistry.recordSuccess(preferred, totalElapsed)
                return ResolvedLyrics(preferred, preferredSong, lyrics)
            }
            if (!lyricsFailed) {
                ProviderHealthRegistry.recordNotFound(preferred, totalElapsed)
            }
        }

        // 2. Fallback: query the rest in parallel, capped so a song with no lyrics cannot hang the UI.
        val collected = mutableListOf<ProviderLyricsResult>()
        try {
            withTimeoutOrNull(FALLBACK_TIMEOUT_MS) {
                searchAllProviders(
                    query = query,
                    includeTranslationNetEase = includeTranslation,
                    includeRomanizationNetEase = includeRomanization,
                    multiPersonWordByWord = multiPersonWordByWord,
                    exclude = setOf(preferred),
                ).collect { collected += it }
            }
        } catch (e: UnknownHostException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keep whatever arrived before the failure.
        }
        return bestResultOf(collected)?.toResolved()
    }

    /**
     * Queries every lyric provider in parallel for [query] (search + lyrics) and emits one result per
     * provider as soon as it finishes. Providers are independent: one failing only affects its own entry.
     * A DNS failure ([UnknownHostException]) is fatal and propagates to the collector so the caller can
     * show the offline state.
     */
    fun searchAllProviders(
        query: SongInfo,
        includeTranslationNetEase: Boolean = false,
        includeRomanizationNetEase: Boolean = false,
        multiPersonWordByWord: Boolean = false,
        exclude: Set<Providers> = emptySet(),
        forceRefresh: Boolean = false,
    ): Flow<ProviderLyricsResult> = channelFlow {
        val providers = Providers.entries.filter { it != Providers.ALL && it !in exclude }
        providers.forEach { provider ->
            launch(Dispatchers.IO) {
                if (!forceRefresh && ProviderHealthRegistry.isCoolingDown(provider)) {
                    send(ProviderLyricsResult(provider, error = ProviderHealthRegistry.COOLING_DOWN_ERROR))
                    return@launch
                }
                val started = SystemClock.elapsedRealtime()
                val result = try {
                    withTimeout(PROVIDER_TIMEOUT_MS) {
                        fetchFromProvider(
                            provider = provider,
                            query = query,
                            includeTranslationNetEase = includeTranslationNetEase,
                            includeRomanizationNetEase = includeRomanizationNetEase,
                            multiPersonWordByWord = multiPersonWordByWord,
                            forceRefresh = forceRefresh,
                        )
                    }
                } catch (e: TimeoutCancellationException) {
                    ProviderLyricsResult(provider, error = "Timed out")
                } catch (e: UnknownHostException) {
                    ProviderHealthRegistry.recordFailure(
                        provider, e, SystemClock.elapsedRealtime() - started
                    )
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ProviderLyricsResult(provider, error = providerErrorMessage(e))
                }
                val elapsed = SystemClock.elapsedRealtime() - started
                when {
                    result.hasLyrics -> ProviderHealthRegistry.recordSuccess(provider, elapsed)
                    result.error == "No match" || result.error == "No timed lyrics" ->
                        ProviderHealthRegistry.recordNotFound(provider, elapsed)
                    result.error != null -> ProviderHealthRegistry.recordFailure(provider, result.error!!, elapsed)
                }
                send(result)
            }
        }
    }

    /** Runs search + lyrics for a single provider without touching the shared current-song state. */
    private suspend fun fetchFromProvider(
        provider: Providers,
        query: SongInfo,
        includeTranslationNetEase: Boolean,
        includeRomanizationNetEase: Boolean,
        multiPersonWordByWord: Boolean,
        forceRefresh: Boolean,
    ): ProviderLyricsResult {
        val song = searchProvider(provider, query, 0, forceRefresh)
            ?: return ProviderLyricsResult(provider, error = "No match")

        val lyrics = lyricsFor(
            provider = provider,
            song = song,
            title = song.songName ?: query.songName,
            artist = song.artistName ?: query.artistName,
            durationMs = song.durationMs ?: query.durationMs,
            includeTranslation = includeTranslationNetEase,
            includeRomanization = includeRomanizationNetEase,
            multiPersonWordByWord = multiPersonWordByWord,
            forceRefresh = forceRefresh,
        )

        return ProviderLyricsResult(
            provider = provider,
            songInfo = song,
            lyrics = lyrics,
            error = if (lyrics == null) "No timed lyrics" else null
        )
    }

    /** Provider search, cached per provider + normalized query + retry offset. */
    private suspend fun searchProvider(
        provider: Providers,
        query: SongInfo,
        offset: Int,
        forceRefresh: Boolean = false,
    ): SongInfo? {
        val key = LyricsCache.searchKey(provider, query, offset)
        if (!forceRefresh) {
            LyricsCache.getSong(key)?.let { return it }
        }

        val song = when (provider) {
            Providers.SPOTIFY -> spotifyAPI.getSongInfo(query, offset)
            Providers.LRCLIB -> LRCLibAPI().getSongInfo(query, offset)
            Providers.NETEASE -> NeteaseAPI().getSongInfo(query, offset)
            Providers.QQMUSIC -> QQMusicAPI().getSongInfo(query, offset)
            Providers.APPLE -> AppleAPI().getSongInfo(query, offset)
            Providers.KUGOU -> KugouAPI().getSongInfo(query, offset)
            Providers.BETTERLYRICS -> BetterLyricsAPI().getSongInfo(query, offset)
            Providers.LYRICSPLUS -> LyricsPlusAPI().getSongInfo(query, offset)
            Providers.ALL -> null
        }

        if (song != null) LyricsCache.putSong(key, song)
        return song
    }

    /**
     * Provider lyrics fetch, cached by track identity + formatting flags. Returns null when the provider
     * has no timed lyrics for the track (also when the track handle it needs is missing).
     */
    private suspend fun lyricsFor(
        provider: Providers,
        song: SongInfo?,
        title: String?,
        artist: String?,
        durationMs: Long?,
        includeTranslation: Boolean,
        includeRomanization: Boolean,
        multiPersonWordByWord: Boolean,
        forceRefresh: Boolean = false,
    ): String? {
        val key = LyricsCache.lyricsKey(
            provider = provider,
            song = song,
            title = title,
            artist = artist,
            durationMs = durationMs,
            includeTranslation = includeTranslation,
            includeRomanization = includeRomanization,
            multiPersonWordByWord = multiPersonWordByWord,
        )
        if (!forceRefresh) {
            LyricsCache.getLyrics(key)?.let { return it }
        }

        val resolvedTitle = title ?: song?.songName
        val resolvedArtist = artist ?: song?.artistName
        val durationSec = (durationMs ?: song?.durationMs)?.let { (it / 1000).toInt() }?.takeIf { it > 0 }

        val lyrics = when (provider) {
            Providers.SPOTIFY -> SpotifyLyricsAPI().getSyncedLyrics(
                resolvedTitle.orEmpty(),
                resolvedArtist.orEmpty(),
                durationMs ?: song?.durationMs,
                multiPersonWordByWord
            )

            Providers.LRCLIB -> song?.lrcLibID?.let { LRCLibAPI().getSyncedLyrics(it) }

            Providers.NETEASE -> song?.neteaseID?.let {
                NeteaseAPI().getSyncedLyrics(it, includeTranslation, includeRomanization)
            }

            Providers.QQMUSIC -> song?.qqSongMid?.let {
                QQMusicAPI().getSyncedLyrics(it, multiPersonWordByWord)
            }

            Providers.APPLE -> song?.appleID?.let {
                AppleAPI().getSyncedLyrics(it, multiPersonWordByWord)
            }

            Providers.KUGOU -> song?.let { kugouSong ->
                kugouSong.kugouHash?.let { hash ->
                    KugouAPI().getSyncedLyrics(hash, kugouSong.kugouAlbumAudioId, durationSec)
                }
            }

            Providers.BETTERLYRICS -> BetterLyricsAPI().getSyncedLyrics(
                resolvedTitle.orEmpty(),
                resolvedArtist.orEmpty(),
                durationSec,
                multiPersonWordByWord
            )

            Providers.LYRICSPLUS -> LyricsPlusAPI().getSyncedLyrics(
                resolvedTitle.orEmpty(),
                resolvedArtist.orEmpty(),
                durationSec,
                multiPersonWordByWord
            )

            Providers.ALL -> null
        }

        val clean = lyrics?.takeIf { it.isNotBlank() }
        if (clean != null) LyricsCache.putLyrics(key, clean)
        return clean
    }

    /**
     * Gets synced lyrics for the track resolved by [getSongInfo], formatted as LRC.
     * @return The synced lyrics as a string, or null when the provider has none.
     */
    suspend fun getSyncedLyrics(
        songTitle: String,
        artistName: String,
        provider: Providers,
        // TODO providers could be a sealed interface to include such parameters
        includeTranslationNetEase: Boolean = false,
        includeRomanizationNetEase: Boolean = false,
        multiPersonWordByWord: Boolean = false,
        unsyncedFallbackMusixmatch: Boolean = true
    ): String? = when (provider) {
        Providers.ALL -> allProvidersChoice?.lyrics
        else -> lyricsFor(
            provider = provider,
            song = currentSong,
            title = songTitle,
            artist = artistName,
            durationMs = currentSong?.durationMs,
            includeTranslation = includeTranslationNetEase,
            includeRomanization = includeRomanizationNetEase,
            multiPersonWordByWord = multiPersonWordByWord,
        )
    }

    /**
     * Musixmatch's public desktop API only returns placeholder lyrics without a signed-in token, so translated
     * lyrics are unavailable now; kept so the (hideable) language selector code path stays functional.
     */
    suspend fun getLyricsInLanguage(songId: Long, language: String): String? = null

    private fun bestResultOf(results: List<ProviderLyricsResult>): ProviderLyricsResult? =
        results
            .filter { it.hasLyrics && it.songInfo != null }
            .sortedWith(
                compareByDescending<ProviderLyricsResult> { it.provider.hasWordByWord }
                    .thenBy { it.provider.ordinal }
            )
            .firstOrNull()

    private fun ProviderLyricsResult.toResolved(): ResolvedLyrics? {
        val song = songInfo ?: return null
        val lrc = lyrics?.takeIf { it.isNotBlank() } ?: return null
        return ResolvedLyrics(provider, song, lrc)
    }

    private fun providerErrorMessage(e: Exception): String = when (e) {
        is NoTrackFoundException, is EmptyQueryException -> "No match"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Request failed"
    }

    private companion object {
        const val PROVIDER_TIMEOUT_MS = 30_000L
        const val FALLBACK_TIMEOUT_MS = 12_000L
    }
}
