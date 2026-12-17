package pl.lambada.songsync.ui.screens.lyricsFetch

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.lambada.songsync.R
import pl.lambada.songsync.data.UserSettingsController
import pl.lambada.songsync.data.remote.lyrics_providers.LyricsProviderService
import pl.lambada.songsync.domain.model.ProviderLyricsResult
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.ui.LocalSong
import pl.lambada.songsync.util.LyricsBackupManager
import pl.lambada.songsync.util.LyricsBackupMode
import pl.lambada.songsync.util.LyricsBackupStore
import pl.lambada.songsync.util.Providers
import pl.lambada.songsync.util.embedLyricsInFile
import pl.lambada.songsync.util.ext.getVersion
import pl.lambada.songsync.util.generateLrcContent
import pl.lambada.songsync.util.isLegacyFileAccessRequired
import pl.lambada.songsync.util.newLyricsFilePath
import pl.lambada.songsync.util.saveToExternalPath
import pl.lambada.songsync.util.showToast
import java.net.UnknownHostException

/**
 * ViewModel class for the main functionality of the app.
 */
class LyricsFetchViewModel(
    val source: LocalSong?,
    val userSettingsController: UserSettingsController,
    private val lyricsProviderService: LyricsProviderService
) : ViewModel() {
    var querySongName by mutableStateOf(source?.songName ?: "")
    var queryArtistName by mutableStateOf(source?.artists ?: "")

    // queryStatus: "Not submitted", "Pending", "Success", "Failed", "AllResults" - used to show different UI
    var queryState by mutableStateOf(
        if (source == null) QueryStatus.NotSubmitted else QueryStatus.Pending
    )
    private var queryOffset by mutableIntStateOf(0)
    var lrcOffset by mutableIntStateOf(0)

    var lyricsFetchState by mutableStateOf<LyricsFetchState>(LyricsFetchState.NotSubmitted)

    /** Provider whose lyrics are currently displayed; differs from selectedProvider after picking in All mode. */
    var activeProvider by mutableStateOf<Providers?>(null)
        private set

    val displayProvider: Providers
        get() = activeProvider ?: userSettingsController.selectedProvider

    private var allSearchJob: Job? = null

    fun loadSongInfo(context: Context, tryingAgain: Boolean = false) {
        if (userSettingsController.selectedProvider == Providers.ALL) {
            loadAllProviderResults(forceRefresh = tryingAgain)
            return
        }
        allSearchJob?.cancel()
        allSearchJob = null
        activeProvider = null

        viewModelScope.launch(Dispatchers.IO) {
            try {
                queryState = QueryStatus.Pending
                lyricsFetchState = LyricsFetchState.NotSubmitted
                queryOffset = if (tryingAgain) queryOffset + 1 else 0

                val resolved = lyricsProviderService.resolveLyrics(
                    query = SongInfo(
                        querySongName,
                        queryArtistName,
                        durationMs = source?.durationMs?.takeIf { userSettingsController.matchByDuration }
                    ),
                    preferred = userSettingsController.selectedProvider,
                    offset = queryOffset,
                    includeTranslation = userSettingsController.includeTranslation,
                    includeRomanization = userSettingsController.includeRomanization,
                    multiPersonWordByWord = userSettingsController.multiPersonWordByWord
                ) ?: error("Error fetching lyrics for the song.")

                // Header shows who actually supplied the lyrics (may be a fallback provider).
                activeProvider = resolved.provider
                queryState = QueryStatus.Success(resolved.songInfo)
                lyricsFetchState = LyricsFetchState.Success(resolved.lyrics)
            } catch (e: Exception) {
                queryState = when (e) {
                    is UnknownHostException -> QueryStatus.NoConnection
                    else -> QueryStatus.Failed(e)
                }
            }
        }
    }

    /**
     * "All providers" mode: puts every source in a pending row and streams results in as each provider
     * finishes searching + fetching its lyrics.
     */
    private fun loadAllProviderResults(forceRefresh: Boolean = false) {
        allSearchJob?.cancel()
        lyricsFetchState = LyricsFetchState.NotSubmitted
        queryOffset = 0
        activeProvider = null

        val providers = Providers.entries.filter { it != Providers.ALL }
        queryState = QueryStatus.AllResults(providers.map { ProviderLyricsResult(it, pending = true) })

        val query = SongInfo(
            querySongName,
            queryArtistName,
            durationMs = source?.durationMs?.takeIf { userSettingsController.matchByDuration }
        )
        allSearchJob = viewModelScope.launch {
            try {
                lyricsProviderService.searchAllProviders(
                    query = query,
                    includeTranslationNetEase = userSettingsController.includeTranslation,
                    includeRomanizationNetEase = userSettingsController.includeRomanization,
                    multiPersonWordByWord = userSettingsController.multiPersonWordByWord,
                    forceRefresh = forceRefresh,
                ).collect { result ->
                    val current = (queryState as? QueryStatus.AllResults)?.results ?: return@collect
                    val updated = current.map { if (it.provider == result.provider) result else it }
                    queryState = QueryStatus.AllResults(updated)
                }
            } catch (e: UnknownHostException) {
                queryState = QueryStatus.NoConnection
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                queryState = QueryStatus.Failed(e)
            }
        }
    }

    /** Uses the lyrics already fetched for [result] and opens the normal preview/save/embed UI. */
    fun useAllProviderResult(result: ProviderLyricsResult) {
        val song = result.songInfo ?: return
        val lyrics = result.lyrics?.takeIf { it.isNotBlank() } ?: return
        allSearchJob?.cancel()
        allSearchJob = null
        activeProvider = result.provider
        queryState = QueryStatus.Success(song)
        lyricsFetchState = LyricsFetchState.Success(lyrics)
    }

    /** Back to the query form from any result state, cancelling an in-flight All-providers search. */
    fun editQuery() {
        allSearchJob?.cancel()
        allSearchJob = null
        activeProvider = null
        lrcOffset = 0
        lyricsFetchState = LyricsFetchState.NotSubmitted
        queryState = QueryStatus.NotSubmitted
    }

    fun saveLyricsToFile(
        lyrics: String,
        song: SongInfo,
        filePath: String?,
        context: Context,
        generatedUsingString: String
    ) {
        val lrcContent = generateLrcContent(song, lyrics, generatedUsingString, lrcOffset, userSettingsController.directlyModifyTimestamps)
        val file = newLyricsFilePath(filePath, song)
        val legacy = isLegacyFileAccessRequired(filePath)

        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                var backupId: String? = null
                try {
                    if (userSettingsController.backupLyricsBeforeOverwrite && filePath != null && !legacy) {
                        backupId = LyricsBackupManager.prepareForSave(
                            context = context,
                            batchId = LyricsBackupManager.SINGLE_BATCH_PREFIX + System.currentTimeMillis(),
                            songPath = filePath,
                            songTitle = song.songName,
                            artist = song.artistName,
                            mode = LyricsBackupMode.LRC,
                            writtenContent = lrcContent,
                        )
                    }
                    if (!legacy) {
                        file.writeText(lrcContent)
                    } else {
                        saveToExternalPath(
                            context = context,
                            sourceFilePath = filePath,
                            lrc = lrcContent,
                            fileName = file.name,
                            newLyricsFilePath = userSettingsController.sdCardPath
                        )
                    }
                    backupId?.let { LyricsBackupStore.commit(context, it) }
                    Result.success(Unit)
                } catch (e: CancellationException) {
                    backupId?.let { LyricsBackupStore.discard(context, it) }
                    throw e
                } catch (e: Exception) {
                    backupId?.let { LyricsBackupStore.discard(context, it) }
                    Result.failure(e)
                }
            }

            outcome
                .onSuccess { showToast(context, R.string.file_saved_to, file.absolutePath) }
                .onFailure { showToast(context, it.message ?: context.getString(R.string.error)) }
        }
    }

    fun embedLyrics(
        lyrics: String,
        filePath: String?,
        context: Context,
        song: SongInfo
    ) {
        val lrcContent = generateLrcContent(song, lyrics, context.getString(R.string.generated_using), lrcOffset, userSettingsController.directlyModifyTimestamps)

        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                var backupId: String? = null
                try {
                    val targetPath = if (filePath != null && filePath.isNotEmpty()) {
                        filePath
                    } else {
                        throw NullPointerException("File path is null")
                    }
                    if (userSettingsController.backupLyricsBeforeOverwrite) {
                        backupId = LyricsBackupManager.prepareForSave(
                            context = context,
                            batchId = LyricsBackupManager.SINGLE_BATCH_PREFIX + System.currentTimeMillis(),
                            songPath = targetPath,
                            songTitle = song.songName,
                            artist = song.artistName,
                            mode = LyricsBackupMode.EMBEDDED,
                            writtenContent = lrcContent,
                        )
                    }
                    val embedded = embedLyricsInFile(context = context, filePath = targetPath, lyrics = lrcContent)
                    if (!embedded) throw IllegalStateException(context.getString(R.string.error))
                    backupId?.let { LyricsBackupStore.commit(context, it) }
                    Result.success(Unit)
                } catch (e: CancellationException) {
                    backupId?.let { LyricsBackupStore.discard(context, it) }
                    throw e
                } catch (e: Exception) {
                    backupId?.let { LyricsBackupStore.discard(context, it) }
                    Result.failure(e)
                }
            }

            outcome
                .onFailure { showToast(context, resolveEmbedErrorMessage(context, it)) }
                .onSuccess { showToast(context, R.string.embedded_lyrics_in_file) }
        }
    }

    fun fetchLyricsInLanguage(songId: Long?, language: String) {
        if (songId == null) return

        viewModelScope.launch(Dispatchers.IO) {
            lyricsFetchState = LyricsFetchState.Pending

            try {
                val lyrics = lyricsProviderService.getLyricsInLanguage(songId, language)
                if (lyrics != null) {
                    lyricsFetchState = LyricsFetchState.Success(lyrics)

                    // Update the currentLanguage in the song info
                    if (queryState is QueryStatus.Success) {
                        val currentSong = (queryState as QueryStatus.Success).song
                        queryState = QueryStatus.Success(
                            currentSong.copy(currentLanguage = language)
                        )
                    }
                } else {
                    lyricsFetchState = LyricsFetchState.Failed(Exception("No lyrics found for this language"))
                }
            } catch (e: Exception) {
                lyricsFetchState = LyricsFetchState.Failed(e)
            }
        }
    }
}

private fun resolveEmbedErrorMessage(context: Context, exception: Throwable): String {
    return when (exception) {
        is NullPointerException -> context.getString(R.string.embed_non_local_song_error)
        else -> exception.message ?: context.getString(R.string.error)
    }
}

sealed interface LyricsFetchState {
    data object NotSubmitted : LyricsFetchState
    data object Pending : LyricsFetchState
    data class Success(val lyrics: String) : LyricsFetchState
    data class Failed(val exception: Exception) : LyricsFetchState
}

sealed interface QueryStatus {
    data object NotSubmitted : QueryStatus
    data object Pending : QueryStatus
    data class Success(val song: SongInfo) : QueryStatus
    data class Failed(val exception: Exception) : QueryStatus
    data class AllResults(val results: List<ProviderLyricsResult>) : QueryStatus
    data object NoConnection : QueryStatus
}
