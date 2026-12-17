package pl.lambada.songsync.ui.screens.home

import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.util.fastMapNotNull
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import pl.lambada.songsync.R
import pl.lambada.songsync.data.UserSettingsController
import pl.lambada.songsync.data.remote.lyrics_providers.LyricsProviderService
import pl.lambada.songsync.domain.model.Song
import pl.lambada.songsync.domain.model.SongInfo
import pl.lambada.songsync.domain.model.SortOrders
import pl.lambada.songsync.domain.model.SortValues
import pl.lambada.songsync.services.NotificationListener
import pl.lambada.songsync.util.downloadLyrics
import pl.lambada.songsync.util.ext.toLrcFile
import pl.lambada.songsync.util.hasLyricsForSong
import java.io.File
import java.util.UUID

/**
 * ViewModel class for the main functionality of the app.
 */
class HomeViewModel(
    val userSettingsController: UserSettingsController,
    private val lyricsProviderService: LyricsProviderService
) : ViewModel() {
    var cachedSongs: List<Song>? = null
    private var batchDownloadJob: Job? = null
    private var lyricsStatusJob: Job? = null

    /** filePath -> whether lyrics exist at the current destination (embedded or sibling .lrc). */
    var songHasLyrics by mutableStateOf<Map<String, Boolean>>(emptyMap())
    val selectedSongs = mutableStateListOf<String>()
    var allSongs by mutableStateOf<List<Song>?>(null)

    var isRefreshing by mutableStateOf(false)

    var searchQuery by mutableStateOf("")

    var playingSongTitle by mutableStateOf("")
    var playingSongArtist by mutableStateOf("")
    var playingSongAlbumArt by mutableStateOf<Uri?>(null)
    var playingSongFilePath by mutableStateOf("")

    // Filter settings
    private var cachedFolders: MutableList<String>? = null
    private var hideFolders = userSettingsController.blacklistedFolders.isNotEmpty()

    // filtered folders/lyrics songs; null means no filter is active (show all songs)
    private var _cachedFilteredSongs = MutableStateFlow<List<Song>?>(null)

    // searching
    private var _searchResults = MutableStateFlow<List<Song>>(emptyList())

    var displaySongs by mutableStateOf(
        when {
            searchQuery.isNotEmpty() -> _searchResults.value
            _cachedFilteredSongs.value != null -> _cachedFilteredSongs.value!!
            else -> allSongs ?: listOf()
        }
    )

    var showFilters by mutableStateOf(false)
    var showSort by mutableStateOf(false)
    var showingSearch by  mutableStateOf(false)
    var showSearch by mutableStateOf(showingSearch)

    val songsToBatchDownload by derivedStateOf {
        if (selectedSongs.isEmpty())
            displaySongs
        else
            (allSongs ?: listOf()).filter { selectedSongs.contains(it.filePath) }.toList()
    }

    init { viewModelScope.launch { updateSongsToDisplay() } }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun updateSongsToDisplay() = coroutineScope {
        snapshotFlow { allSongs }
            .filterNotNull()
            // simple .combine wasn't enough apparently, so im using this
            .flatMapLatest { all ->
                _cachedFilteredSongs.combine(_searchResults) { filteredSongs, searchResults ->
                    when {
                        searchQuery.isNotEmpty() -> searchResults
                        filteredSongs != null -> filteredSongs
                        else -> all
                    }
                }
            }.collect { newDisplaySongs ->
                displaySongs = newDisplaySongs
            }
    }

    fun updateAllSongs(context: Context, sortBy: SortValues, sortOrder: SortOrders) = viewModelScope.launch(Dispatchers.IO) {
        allSongs = getAllSongs(context, sortBy, sortOrder)
        refreshLyricsStatus(context)
    }

    /** Recomputes the per-row "has lyrics" badge on a background thread; safe to call repeatedly. */
    fun refreshLyricsStatus(context: Context) {
        val songs = cachedSongs ?: allSongs ?: return
        val embedded = userSettingsController.embedLyricsIntoFiles
        val appContext = context.applicationContext
        lyricsStatusJob?.cancel()
        lyricsStatusJob = viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                songs.mapNotNull { song ->
                    song.filePath?.let { path -> path to hasLyricsForSong(appContext, path, embedded) }
                }.toMap()
            }
            songHasLyrics = status
        }
    }

    /**
     * Loads all songs from the MediaStore.
     * @param context The application context.
     * @return A list of Song objects representing the songs.
     */
    private fun getAllSongs(context: Context, sortBy: SortValues, sortOrder: SortOrders): List<Song> {
        return cachedSongs ?: run {
            val selection = MediaStore.Audio.Media.IS_MUSIC + "!= 0"
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
            )
            val sortOrder = sortBy.name + " " + sortOrder.queryName

            val songs = mutableListOf<Song>()
            val cursor = try {
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    null,
                    sortOrder
                )
            } catch (e: SecurityException) {
                // Storage access missing/revoked: Home shows the "grant access" banner instead.
                null
            }

            cursor?.use {
                val titleColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumIdColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val pathColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val durationColumn = it.getColumnIndex(MediaStore.Audio.Media.DURATION)

                while (it.moveToNext()) {
                    val title = it.getString(titleColumn).let { str ->
                        if (str == "<unknown>") null else str
                    }
                    val artist = it.getString(artistColumn).let { str ->
                        if (str == "<unknown>") null else str
                    }
                    val albumId = it.getLong(albumIdColumn)
                    val filePath = it.getString(pathColumn)
                    val durationMs = if (durationColumn >= 0) {
                        it.getLong(durationColumn).takeIf { duration -> duration > 0 }
                    } else null

                    @Suppress("SpellCheckingInspection")
                    val sArtworkUri = Uri.parse("content://media/external/audio/albumart")
                    val imgUri = ContentUris.withAppendedId(
                        sArtworkUri,
                        albumId
                    )

                    val song = Song(title, artist, imgUri, filePath, durationMs)
                    songs.add(song)
                }
            }
            cursor?.close()
            cachedSongs = songs
            viewModelScope.launch { filterSongs(context) }
            viewModelScope.launch { updatePlayingSongInfo(context) }
            cachedSongs!!
        }
    }

    /**
     * Updates song search (filter) results based on the query.
     * @param query The search query.
     */
    fun updateSearchResults(query: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val activeFilter = _cachedFilteredSongs.value
            if (query.isEmpty()) {
                _searchResults.value = activeFilter.orEmpty()
                return@launch
            }

            val data: List<Song> = activeFilter ?: cachedSongs ?: return@launch

            val results = data.filter {
                it.title?.contains(query, ignoreCase = true) == true ||
                it.artist?.contains(query, ignoreCase = true) == true
            }

            _searchResults.value = results
        }
    }

    /**
     * Loads all songs' folders
     * @param context The application context.
     * @return A list of folders.
     */
    fun getSongFolders(context: Context): List<String> {
        return cachedFolders ?: run {
            val folders = mutableListOf<String>()

            for (song in getAllSongs(context, SortValues.TITLE, SortOrders.ASCENDING)) {
                val path = song.filePath
                val folder = path?.substring(0, path.lastIndexOf("/"))
                if (folder != null && !folders.contains(folder))
                    folders.add(folder)
            }

            cachedFolders = folders
            cachedFolders!!
        }
    }

    /**
     * Filter songs based on user's preferences.
     * @return A list of songs depending on the user's preferences. If no preferences are set, null is returned, so app will use all songs.
     */
    fun filterSongs(context: Context) = viewModelScope.launch {
        val songs = cachedSongs ?: return@launch
        hideFolders = userSettingsController.blacklistedFolders.isNotEmpty()
        val hideLyrics = userSettingsController.hideLyrics
        val blacklisted = userSettingsController.blacklistedFolders.toSet()
        val embedded = userSettingsController.embedLyricsIntoFiles
        val appContext = context.applicationContext

        val filtered: List<Song>? = if (!hideLyrics && !hideFolders) {
            null
        } else {
            withContext(Dispatchers.IO) {
                songs.filter { song ->
                    val inBlacklistedFolder = !blacklisted.isEmpty() && song.filePath?.let { path ->
                        val folder = path.substring(0, path.lastIndexOf("/"))
                        folder in blacklisted
                    } == true
                    if (hideFolders && inBlacklistedFolder) return@filter false
                    if (hideLyrics) {
                        val path = song.filePath ?: return@filter true
                        !hasLyricsForSong(appContext, path, embedded)
                    } else {
                        true
                    }
                }
            }
        }
        _cachedFilteredSongs.value = filtered
    }

    /** Selects every displayed song whose lyrics are missing at the current destination. */
    fun selectMissingLyricsSongs(context: Context) = viewModelScope.launch {
        val embedded = userSettingsController.embedLyricsIntoFiles
        val appContext = context.applicationContext
        val candidates = displaySongs.mapNotNull { song -> song.filePath?.let { it to song } }
        val missing = withContext(Dispatchers.IO) {
            candidates.filter { (path, _) -> !hasLyricsForSong(appContext, path, embedded) }.map { it.first }
        }
        selectedSongs.clear()
        selectedSongs.addAll(missing)
        if (missing.isNotEmpty()) {
            showSearch = false
            showingSearch = false
        }
    }

    fun invertSongSelection() = viewModelScope.launch {
        val newSelectedSongs = displaySongs.filter { it.filePath !in selectedSongs }
        selectedSongs.clear()
        selectedSongs.addAll(newSelectedSongs.mapNotNull { it.filePath })
    }

    fun selectAllDisplayingSongs() = viewModelScope.launch {
        selectedSongs.clear()
        selectedSongs.addAll(displaySongs.fastMapNotNull { it.filePath })
    }

    fun onHideLyricsChange(newHideLyrics: Boolean) {
        userSettingsController.updateHideLyrics(newHideLyrics)
    }

    fun onToggleFolderBlacklist(folder: String, blacklisted: Boolean) {
        if (blacklisted) {
            userSettingsController.updateBlacklistedFolders(
                userSettingsController.blacklistedFolders + folder
            )
        } else {
            userSettingsController.updateBlacklistedFolders(
                userSettingsController.blacklistedFolders - folder
            )
        }
    }

    suspend fun getSongInfo(query: SongInfo): SongInfo? =
        lyricsProviderService.getSongInfo(query, provider = userSettingsController.selectedProvider)

    suspend fun getSyncedLyrics(title: String, artist: String): String? {
        return try {
            lyricsProviderService.getSyncedLyrics(
                title,
                artist,
                provider = userSettingsController.selectedProvider,
                includeTranslationNetEase = userSettingsController.includeTranslation,
                includeRomanizationNetEase = userSettingsController.includeRomanization,
                multiPersonWordByWord = userSettingsController.multiPersonWordByWord,
                unsyncedFallbackMusixmatch = userSettingsController.unsyncedFallbackMusixmatch
            )
        } catch (e: Exception) {
            null
        }
    }

    fun selectSong(song: Song, newValue: Boolean) {
        if (newValue) {
            song.filePath?.let { selectedSongs.add(it) }
            showSearch = false
            showingSearch = false
        } else {
            selectedSongs.remove(song.filePath)

            if (selectedSongs.size == 0 && searchQuery.isNotEmpty())
                showingSearch = true // show again but don't focus
        }
    }

    fun batchDownloadLyrics(
        context: Context,
        songs: List<Song> = songsToBatchDownload,
        onProgressUpdate: (
            successCount: Int,
            noLyricsCount: Int,
            failedCount: Int,
            skippedCount: Int
        ) -> Unit,
        onDownloadComplete: (batchId: String) -> Unit,
        onRateLimitReached: () -> Unit,
        onFailedSong: (Song) -> Unit = {},
    ) {
        batchDownloadJob?.cancel()
        batchDownloadJob = viewModelScope.launch {
            val batchId = "batch-${System.currentTimeMillis()}"
            downloadLyrics(
                songs = songs,
                viewModel = this@HomeViewModel,
                context = context,
                batchId = batchId,
                onProgressUpdate = onProgressUpdate,
                onDownloadComplete = { onDownloadComplete(batchId) },
                onRateLimitReached = onRateLimitReached,
                onFailedSong = onFailedSong,
            )
        }
    }

    /** Stops the running batch after the current suspension point. Finished songs stay saved. */
    fun cancelBatchDownload() {
        batchDownloadJob?.cancel()
        batchDownloadJob = null
    }

    fun updatePlayingSongInfo(context: Context) = runCatching {
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val controllers = msm.getActiveSessions(ComponentName(context, NotificationListener::class.java))
        val metadata = controllers[0].metadata
        playingSongTitle = metadata!!.getString(MediaMetadata.METADATA_KEY_TITLE) ?: context.getString(R.string.unknown)
        playingSongArtist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: context.getString(R.string.unknown)
        playingSongFilePath =  try {
            allSongs!!.filter {
                (it.title == playingSongTitle || (it.title == null && playingSongTitle == context.getString(R.string.unknown)))
                &&
                (it.artist == playingSongArtist || (it.artist == null && playingSongArtist == context.getString(R.string.unknown)))
            }[0].filePath!! + ".nowplaying" // shared transition uses path as key, add to avoid breaking stuff
        } catch (e: IndexOutOfBoundsException) {
            ""
        }
        playingSongAlbumArt = try {
            metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)!!.let {
                // not same name of files because img won't update, cache dir cleared at app start
                val file = File(context.cacheDir, "${UUID.randomUUID()}.jpg")
                it.compress(Bitmap.CompressFormat.JPEG, 100, file.outputStream())
                Uri.parse(file.absolutePath)
            }
        } catch (e: NullPointerException) {
            null
        }
    }.onFailure {
        playingSongTitle = ""
        playingSongArtist = ""
        playingSongFilePath = ""
        playingSongAlbumArt = null
    }
}