@file:Suppress("SpellCheckingInspection")

package pl.lambada.songsync.ui.screens.settings

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import pl.lambada.songsync.R
import pl.lambada.songsync.data.remote.UpdateState
import pl.lambada.songsync.data.UserSettingsController
import pl.lambada.songsync.ui.components.SettingsHeadLabel
import pl.lambada.songsync.ui.screens.settings.components.OffsetModeSwitch
import pl.lambada.songsync.ui.screens.settings.components.SettingsScreenTopBar
import pl.lambada.songsync.ui.screens.settings.components.AppInfoSection
import pl.lambada.songsync.ui.screens.settings.components.ContributorsSection
import pl.lambada.songsync.ui.screens.settings.components.CreditsSection
import pl.lambada.songsync.ui.screens.settings.components.ExternalLinkSection
import pl.lambada.songsync.ui.screens.settings.components.BackupsEntry
import pl.lambada.songsync.ui.screens.settings.components.BackupLyricsSwitch
import pl.lambada.songsync.ui.screens.settings.components.CacheEntry
import pl.lambada.songsync.ui.screens.settings.components.CacheManagementDialog
import pl.lambada.songsync.ui.screens.settings.components.ProviderHealthDialog
import pl.lambada.songsync.ui.screens.settings.components.ProviderHealthEntry
import pl.lambada.songsync.ui.screens.settings.components.MatchDurationSwitch
import pl.lambada.songsync.ui.screens.settings.components.ProviderBackoffSwitch
import pl.lambada.songsync.ui.screens.settings.components.ShowLyricsStatusSwitch
import pl.lambada.songsync.ui.screens.settings.components.MarqueeSwitch
import pl.lambada.songsync.ui.screens.settings.components.MultiPersonSwitch
import pl.lambada.songsync.ui.screens.settings.components.PureBlackThemeSwitch
import pl.lambada.songsync.ui.screens.settings.components.RomanizationSwitch
import pl.lambada.songsync.ui.screens.settings.components.SdCardPathSetting
import pl.lambada.songsync.ui.screens.settings.components.ShowPathSwitch
import pl.lambada.songsync.ui.screens.settings.components.SupportSection
import pl.lambada.songsync.ui.screens.settings.components.SyncedLyricsSwitch
import pl.lambada.songsync.ui.screens.settings.components.TranslationSection
import pl.lambada.songsync.ui.screens.settings.components.TranslationSwitch
import pl.lambada.songsync.ui.screens.settings.components.UpdateAvailableDialog
import pl.lambada.songsync.ui.screens.settings.components.permissions.AllFilesAccess
import pl.lambada.songsync.ui.screens.settings.components.permissions.NotificationPermission
import pl.lambada.songsync.ui.screens.settings.components.permissions.PermissionItem
import pl.lambada.songsync.ui.screens.settings.components.permissions.PostNotifications
import pl.lambada.songsync.util.ext.getVersion
import pl.lambada.songsync.util.hasAllFilesAccess
import pl.lambada.songsync.util.hasNotificationListenerAccess
import pl.lambada.songsync.util.hasPostNotificationsPermission
import pl.lambada.songsync.ui.ScreenBackups

/**
 * Composable function for AboutScreen component.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    userSettingsController: UserSettingsController,
    navController: NavController
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = context.getVersion()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    // Permission state is not observable, so recompute it whenever the user comes back from a
    // system permission / settings screen.
    var permissionRefresh by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionRefresh++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val allFilesAccessGranted = remember(permissionRefresh) { context.hasAllFilesAccess() }
    val notificationPermissionGranted = remember(permissionRefresh) {
        context.hasPostNotificationsPermission()
    }
    val notificationListenerGranted = remember(permissionRefresh) {
        context.hasNotificationListenerAccess()
    }
    var allFilesAccessClicked by remember { mutableStateOf(false) }
    var notificationClicked by remember { mutableStateOf(false) }
    var notificationListenerClicked by remember { mutableStateOf(false) }
    var cacheDialogOpen by remember { mutableStateOf(false) }
    var providerHealthDialogOpen by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            SettingsScreenTopBar(
                navController = navController,
                scrollBehavior = scrollBehavior
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = paddingValues
        ) {
            item { SettingsHeadLabel(label = stringResource(id = R.string.theme)) }
            item {
                if (isSystemInDarkTheme()) PureBlackThemeSwitch(
                    selected = userSettingsController.pureBlack,
                    onToggle = { userSettingsController.updatePureBlack(it) }
                )
            }
            item {
                MarqueeSwitch(
                    selected = userSettingsController.disableMarquee,
                    onToggle = { userSettingsController.updateDisableMarquee(it) }
                )
            }
            item {
                ShowPathSwitch(
                    selected = userSettingsController.showPath,
                    onToggle = { userSettingsController.updateShowPath(it) }
                )
            }
            item {
                ShowLyricsStatusSwitch(
                    selected = userSettingsController.showLyricsStatus,
                    onToggle = { userSettingsController.updateShowLyricsStatus(it) }
                )
            }

            item { SettingsHeadLabel(label = stringResource(id = R.string.provider)) }
            item {
                TranslationSwitch(
                    selected = userSettingsController.includeTranslation,
                    onToggle = { userSettingsController.updateIncludeTranslation(it) }
                )
            }
            item {
                RomanizationSwitch(
                    selected = userSettingsController.includeRomanization,
                    onToggle = { userSettingsController.updateIncludeRomanization(it) }
                )
            }
            item {
                MultiPersonSwitch(
                    selected = userSettingsController.multiPersonWordByWord,
                    onToggle = { userSettingsController.updateMultiPersonWordByWord(it) }
                )
            }
            item {
                SyncedLyricsSwitch(
                    selected = userSettingsController.unsyncedFallbackMusixmatch,
                    onToggle = { userSettingsController.updateUnsyncedFallbackMusixmatch(it) }
                )
            }
            item {
                OffsetModeSwitch(
                    selected = userSettingsController.directlyModifyTimestamps,
                    onToggle = { userSettingsController.updateDirectlyModifyTimestamps(it) }
                )
            }
            item {
                BackupLyricsSwitch(
                    selected = userSettingsController.backupLyricsBeforeOverwrite,
                    onToggle = { userSettingsController.updateBackupLyricsBeforeOverwrite(it) }
                )
            }
            item {
                MatchDurationSwitch(
                    selected = userSettingsController.matchByDuration,
                    onToggle = { userSettingsController.updateMatchByDuration(it) }
                )
            }
            item {
                ProviderBackoffSwitch(
                    selected = userSettingsController.providerBackoffEnabled,
                    onToggle = { userSettingsController.updateProviderBackoffEnabled(it) }
                )
            }

            item { SettingsHeadLabel(label = stringResource(R.string.lyrics_backups)) }
            item {
                BackupsEntry(onClick = { navController.navigate(ScreenBackups) })
            }

            item { SettingsHeadLabel(label = stringResource(R.string.lyrics_cache)) }
            item {
                CacheEntry(onClick = { cacheDialogOpen = true })
            }

            item { SettingsHeadLabel(label = stringResource(R.string.provider_health)) }
            item {
                ProviderHealthEntry(onClick = { providerHealthDialogOpen = true })
            }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                item { SettingsHeadLabel(label = stringResource(R.string.sd_card)) }
                item {
                    SdCardPathSetting(
                        sdPath = userSettingsController.sdCardPath,
                        onClearPath = { userSettingsController.updateSdCardPath("") },
                        onUpdatePath = { newPath ->
                            userSettingsController.updateSdCardPath(
                                newPath
                            )
                        }
                    )
                }
            }

            item { SettingsHeadLabel(label = stringResource(R.string.permissions)) }
            item {
                PermissionItem(
                    title = R.string.all_files_access,
                    description = R.string.all_files_access_description,
                    granted = allFilesAccessGranted,
                    onClick = { allFilesAccessClicked = true }
                )
            }
            if (allFilesAccessClicked) {
                item {
                    AllFilesAccess(
                        onGranted = { allFilesAccessClicked = false },
                        onDismiss = {
                            allFilesAccessClicked = false
                            permissionRefresh++
                        }
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                item {
                    PermissionItem(
                        title = R.string.show_notification_permission,
                        description = R.string.show_notification_description,
                        granted = notificationPermissionGranted,
                        onClick = { notificationClicked = true }
                    )
                }
                if (notificationClicked) {
                    item {
                        PostNotifications(
                            onGranted = { notificationClicked = false },
                            onDismiss = {
                                notificationClicked = false
                                permissionRefresh++
                            }
                        )
                    }
                }
            }
            item {
                PermissionItem(
                    title = R.string.notification_access,
                    description = R.string.notification_access_description,
                    granted = notificationListenerGranted,
                    onClick = { notificationListenerClicked = true }
                )
            }
            if (notificationListenerClicked) {
                item {
                    NotificationPermission(
                        onGranted = { notificationListenerClicked = false },
                        onDismiss = {
                            notificationListenerClicked = false
                            permissionRefresh++
                        }
                    )
                }
            }

            item { SettingsHeadLabel(label = stringResource(R.string.about_songsync)) }
            item {
                AppInfoSection(
                    version = version,
                    onCheckForUpdates = { viewModel.checkForUpdates(context) }
                )
            }

            item { SettingsHeadLabel(label = stringResource(R.string.source_code)) }
            item {
                ExternalLinkSection(
                    url = "https://github.com/Lambada10/SongSync",
                    uriHandler = uriHandler
                )
            }

            item { SettingsHeadLabel(stringResource(R.string.support)) }
            item { SupportSection(uriHandler = uriHandler) }

            item { SettingsHeadLabel(label = stringResource(id = R.string.translation)) }
            item { TranslationSection(uriHandler = uriHandler) }

            item { SettingsHeadLabel(stringResource(R.string.contributors)) }
            item { ContributorsSection(uriHandler = uriHandler) }

            item { SettingsHeadLabel(label = stringResource(id = R.string.thanks_to)) }
            item { CreditsSection(uriHandler = uriHandler) }
        }
    }

    if (cacheDialogOpen) {
        CacheManagementDialog(onDismiss = { cacheDialogOpen = false })
    }
    if (providerHealthDialogOpen) {
        ProviderHealthDialog(onDismiss = { providerHealthDialogOpen = false })
    }

    val updateState = viewModel.updateState
    if (updateState is UpdateState.UpdateAvailable) {
        UpdateAvailableDialog(
            onDismiss = viewModel::dismissUpdate,
            onDownloadRequest = { uriHandler.openUri(updateState.release.htmlURL) },
            latestVersion = updateState.release.tagName,
            currentVersion = version,
            changelog = updateState.release.changelog ?: ""
        )
    }
}
