package pl.lambada.songsync.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import pl.lambada.songsync.domain.model.SortOrders
import pl.lambada.songsync.domain.model.SortValues
import pl.lambada.songsync.util.Providers
import pl.lambada.songsync.util.ProviderHealthRegistry
import pl.lambada.songsync.util.get
import pl.lambada.songsync.util.set

class UserSettingsController(private val dataStore: DataStore<Preferences>) {
    var embedLyricsIntoFiles by mutableStateOf(dataStore.get(embedKey, false))
        private set

    var skipExistingLyrics by mutableStateOf(dataStore.get(skipExistingLyricsKey, true))
        private set

    var backupLyricsBeforeOverwrite by mutableStateOf(
        dataStore.get(backupLyricsBeforeOverwriteKey, true)
    )
        private set

    var matchByDuration by mutableStateOf(dataStore.get(matchByDurationKey, true))
        private set

    var selectedProvider by mutableStateOf(
        Providers.entries
            .find { it.displayName == dataStore.get(selectedProviderKey, Providers.SPOTIFY.displayName) }
            ?: Providers.SPOTIFY
    )
        private set

    var blacklistedFolders by mutableStateOf(
        dataStore.get(blacklistedFoldersKey, "").split(",")
    )
        private set

    var hideLyrics by mutableStateOf(dataStore.get(hideLyricsKey, false))
        private set

    var includeTranslation by mutableStateOf(dataStore.get(includeTranslationKey, false))
        private set

    var includeRomanization by mutableStateOf(dataStore.get(includeRomanizationKey, false))
        private set

    var multiPersonWordByWord by mutableStateOf(dataStore.get(multiPersonWordByWordKey, true))
        private set

    var unsyncedFallbackMusixmatch by mutableStateOf(dataStore.get(unsyncedFallbackMusixmatchKey, true))
        private set

    var pureBlack by mutableStateOf(dataStore.get(pureBlackKey, false))
        private set

    var disableMarquee by mutableStateOf(dataStore.get(disableMarqueeKey, false))
        private set

    var sdCardPath by mutableStateOf(dataStore.get(sdCardPathKey, null))
        private set

    var showPath by mutableStateOf(dataStore.get(showPathKey, false))
        private set

    var showLyricsStatus by mutableStateOf(dataStore.get(showLyricsStatusKey, true))
        private set

    var providerBackoffEnabled by mutableStateOf(dataStore.get(providerBackoffKey, true))
        private set

    var deleteLrcAfterEmbedding by mutableStateOf(dataStore.get(deleteLrcAfterEmbeddingKey, true))
        private set

    var directlyModifyTimestamps by mutableStateOf(dataStore.get(directlyModifyTimestampsKey, true))
        private set

    var sortOrder by mutableStateOf(
        SortOrders.entries
            .find { it.queryName == dataStore.get(sortOrderKey, SortOrders.ASCENDING.queryName) }!!
    )
        private set

    var sortBy by mutableStateOf(
        SortValues.entries
            .find { it.name == dataStore.get(sortByKey, SortValues.TITLE.name) }!!
    )
        private set

    fun updateEmbedLyrics(to: Boolean) {
        dataStore.set(embedKey, to)
        embedLyricsIntoFiles = to
    }

    fun updateSkipExistingLyrics(to: Boolean) {
        dataStore.set(skipExistingLyricsKey, to)
        skipExistingLyrics = to
    }

    fun updateBackupLyricsBeforeOverwrite(to: Boolean) {
        dataStore.set(backupLyricsBeforeOverwriteKey, to)
        backupLyricsBeforeOverwrite = to
    }

    fun updateMatchByDuration(to: Boolean) {
        dataStore.set(matchByDurationKey, to)
        matchByDuration = to
    }

    fun updateSelectedProviders(to: Providers) {
        dataStore.set(selectedProviderKey, to.displayName)
        selectedProvider = to
    }

    fun updateBlacklistedFolders(to: List<String>) {
        dataStore.set(blacklistedFoldersKey, to.joinToString(","))
        blacklistedFolders = to
    }

    fun updateHideLyrics(to: Boolean) {
        dataStore.set(hideLyricsKey, to)
        hideLyrics = to
    }

    fun updateIncludeTranslation(to: Boolean) {
        dataStore.set(includeTranslationKey, to)
        includeTranslation = to
    }

    fun updateIncludeRomanization(to: Boolean) {
        dataStore.set(includeRomanizationKey, to)
        includeRomanization = to
    }

    fun updateMultiPersonWordByWord(to: Boolean) {
        dataStore.set(multiPersonWordByWordKey, to)
        multiPersonWordByWord = to
    }

    fun updateUnsyncedFallbackMusixmatch(to: Boolean) {
        dataStore.set(unsyncedFallbackMusixmatchKey, to)
        unsyncedFallbackMusixmatch = to
    }

    fun updateDisableMarquee(to: Boolean) {
        dataStore.set(disableMarqueeKey, to)
        disableMarquee = to
    }

    fun updatePureBlack(to: Boolean) {
        dataStore.set(pureBlackKey, to)
        pureBlack = to
    }

    fun updateSdCardPath(to: String) {
        dataStore.set(sdCardPathKey, to)
        sdCardPath = to
    }

    fun updateShowPath(to: Boolean) {
        dataStore.set(showPathKey, to)
        showPath = to
    }

    fun updateShowLyricsStatus(to: Boolean) {
        dataStore.set(showLyricsStatusKey, to)
        showLyricsStatus = to
    }

    fun updateProviderBackoffEnabled(to: Boolean) {
        dataStore.set(providerBackoffKey, to)
        providerBackoffEnabled = to
        ProviderHealthRegistry.backoffEnabled = to
        if (!to) ProviderHealthRegistry.resetCooldowns()
    }

    fun updateDeleteLrcAfterEmbedding(to: Boolean) {
        dataStore.set(deleteLrcAfterEmbeddingKey, to)
        deleteLrcAfterEmbedding = to
    }

    fun updateDirectlyModifyTimestamps(to: Boolean) {
        dataStore.set(directlyModifyTimestampsKey, to)
        directlyModifyTimestamps = to
    }

    fun updateSortOrder(to: SortOrders) {
        dataStore.set(sortOrderKey, to.queryName)
        sortOrder = to
    }

    fun updateSortBy(to: SortValues) {
        dataStore.set(sortByKey, to.name)
        sortBy = to
    }

    init {
        ProviderHealthRegistry.backoffEnabled = providerBackoffEnabled
    }
}

private val embedKey = booleanPreferencesKey("embed_lyrics")
private val skipExistingLyricsKey = booleanPreferencesKey("skip_existing_lyrics")
private val backupLyricsBeforeOverwriteKey = booleanPreferencesKey("backup_lyrics_before_overwrite")
private val matchByDurationKey = booleanPreferencesKey("match_by_duration")
private val selectedProviderKey = stringPreferencesKey("provider")
private val blacklistedFoldersKey = stringPreferencesKey("blacklist")
private val hideLyricsKey = booleanPreferencesKey("hide_lyrics")
private val includeTranslationKey = booleanPreferencesKey("include_translation")
private val includeRomanizationKey = booleanPreferencesKey("include_romanization")
private val multiPersonWordByWordKey = booleanPreferencesKey("multi_person_word_by_word")
private val unsyncedFallbackMusixmatchKey = booleanPreferencesKey("unsynced_lyrics_fallback")
private val disableMarqueeKey = booleanPreferencesKey("marquee_disable")
private val pureBlackKey = booleanPreferencesKey("pure_black")
private val sdCardPathKey = stringPreferencesKey("sd_card_path")
private val showPathKey = booleanPreferencesKey("show_path")
private val showLyricsStatusKey = booleanPreferencesKey("show_lyrics_status")
private val providerBackoffKey = booleanPreferencesKey("provider_backoff_enabled")
private val deleteLrcAfterEmbeddingKey = booleanPreferencesKey("delete_lrc_after_embedding")
private val sortOrderKey = stringPreferencesKey("sort_order")
private val sortByKey = stringPreferencesKey("sort_by")
private val directlyModifyTimestampsKey = booleanPreferencesKey("directly_modify_timestamps")