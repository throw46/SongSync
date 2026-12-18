package pl.lambada.songsync.ui.screens.home.components

import android.annotation.SuppressLint
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.lambada.songsync.R
import pl.lambada.songsync.domain.model.Song
import pl.lambada.songsync.ui.screens.home.HomeViewModel
import pl.lambada.songsync.ui.screens.home.components.batchDownload.BatchDownloadWarningDialog
import pl.lambada.songsync.ui.screens.home.components.batchDownload.DownloadCompleteDialog
import pl.lambada.songsync.ui.screens.home.components.batchDownload.DownloadProgressDialog
import pl.lambada.songsync.ui.screens.home.components.batchDownload.LegacyPromptDialog
import pl.lambada.songsync.ui.screens.home.components.batchDownload.RateLimitedDialog
import pl.lambada.songsync.util.FailedSong
import pl.lambada.songsync.util.LyricsBackupEntry
import pl.lambada.songsync.util.LyricsBackupManager
import pl.lambada.songsync.util.LyricsBackupStore
import pl.lambada.songsync.util.RestoreReport
import kotlin.math.roundToInt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text

@SuppressLint("StringFormatMatches")
@Composable
fun BatchDownloadLyrics(viewModel: HomeViewModel, onDone: () -> Unit) {
    val songs = viewModel.songsToBatchDownload
    var uiState by rememberSaveable { mutableStateOf(UiState.Warning) }
    var successCount by rememberSaveable { mutableIntStateOf(0) }
    var noLyricsCount by rememberSaveable { mutableIntStateOf(0) }
    var failedCount by rememberSaveable { mutableIntStateOf(0) }
    var skippedCount by rememberSaveable { mutableIntStateOf(0) }
    var batchId by rememberSaveable { mutableStateOf<String?>(null) }
    var batchSongs by remember { mutableStateOf(songs.toList()) }
    var failedSongs by remember { mutableStateOf<List<FailedSong>>(emptyList()) }
    var undoEntries by remember { mutableStateOf<List<LyricsBackupEntry>>(emptyList()) }
    var restoreRequest by remember { mutableStateOf<List<LyricsBackupEntry>?>(null) }
    var conflictEntries by remember { mutableStateOf<List<LyricsBackupEntry>?>(null) }
    var firstReport by remember { mutableStateOf<RestoreReport?>(null) }
    var lastReport by remember { mutableStateOf<RestoreReport?>(null) }
    val count = successCount + failedCount + noLyricsCount + skippedCount
    val total = batchSongs.size
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(uiState, batchId) {
        undoEntries = if (uiState == UiState.Done && batchId != null) {
            withContext(Dispatchers.IO) {
                LyricsBackupStore.entriesForBatch(context, batchId!!)
            }
        } else {
            emptyList()
        }
    }

    val startBatchDownload = remember {
        { songsToProcess: List<Song> ->
            viewModel.batchDownloadLyrics(
                context,
                songs = songsToProcess,
                onProgressUpdate = { newSuccessCount, newNoLyricsCount, newFailedCount, newSkippedCount ->
                    if (uiState == UiState.Pending) {
                        successCount = newSuccessCount
                        noLyricsCount = newNoLyricsCount
                        failedCount = newFailedCount
                        skippedCount = newSkippedCount
                    }
                },
                onDownloadComplete = { completedBatchId ->
                    if (uiState == UiState.Pending) {
                        batchId = completedBatchId
                        uiState = UiState.Done
                        viewModel.refreshLyricsStatus()
                    }
                },
                onRateLimitReached = {
                    if (uiState == UiState.Pending) {
                        uiState = UiState.RateLimited
                        viewModel.cancelBatchDownload()
                        viewModel.refreshLyricsStatus()
                    }
                },
                onFailedSong = { failure ->
                    if (uiState == UiState.Pending) {
                        failedSongs = failedSongs + failure
                    }
                }
            )
        }
    }

    when (uiState) {
        UiState.Cancelled -> onDone()
        UiState.Warning -> BatchDownloadWarningDialog(
            songsCount = songs.size,
            onConfirm = {
                batchSongs = songs.toList()
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    uiState = UiState.LegacyPrompt
                } else {
                    // Set Pending before starting: a batch where every song is skipped can finish
                    // without ever suspending, and its completion callback must not see Warning.
                    uiState = UiState.Pending
                    startBatchDownload(batchSongs)
                }
            },
            onDismiss = { uiState = UiState.Cancelled },
            embedLyrics = viewModel.userSettingsController.embedLyricsIntoFiles,
            onEmbedLyricsChangeRequest = viewModel.userSettingsController::updateEmbedLyrics,
            skipExistingLyrics = viewModel.userSettingsController.skipExistingLyrics,
            onSkipExistingLyricsChangeRequest = viewModel.userSettingsController::updateSkipExistingLyrics,
        )

        UiState.LegacyPrompt -> LegacyPromptDialog(
            onConfirm = {
                uiState = UiState.Pending
                startBatchDownload(batchSongs)
            },
            onDismiss = { uiState = UiState.Cancelled }
        )

        UiState.Pending -> {
            val percentage =
                if (total != 0) (count.toFloat() / total.toFloat() * 100).roundToInt() else 0

            DownloadProgressDialog(
                currentSongTitle = if (total > 0) batchSongs.getOrNull(count % total)?.title else null,
                count = count,
                total = total,
                percentage = percentage,
                successCount = successCount,
                noLyricsCount = noLyricsCount,
                failedCount = failedCount,
                skippedCount = skippedCount,
                onCancel = {
                    uiState = UiState.Cancelled
                    viewModel.cancelBatchDownload()
                    viewModel.refreshLyricsStatus()
                },
                disableMarquee = viewModel.userSettingsController.disableMarquee
            )
        }

        UiState.Done -> DownloadCompleteDialog(
            successCount = successCount,
            noLyricsCount = noLyricsCount,
            failedCount = failedCount,
            skippedCount = skippedCount,
            canUndo = undoEntries.isNotEmpty(),
            onUndo = { restoreRequest = undoEntries },
            failedSongs = failedSongs,
            onRetryFailed = {
                val retry = failedSongs.map { it.song }
                failedSongs = emptyList()
                batchId = null
                undoEntries = emptyList()
                successCount = 0
                noLyricsCount = 0
                failedCount = 0
                skippedCount = 0
                batchSongs = retry
                uiState = UiState.Pending
                startBatchDownload(retry)
            },
            onDismiss = { uiState = UiState.Cancelled }
        )

        UiState.RateLimited -> RateLimitedDialog(
            failedSongs = failedSongs,
            onDismiss = { uiState = UiState.Cancelled }
        )
    }

    fun runRestore(entries: List<LyricsBackupEntry>, force: Boolean, prior: RestoreReport?) {
        scope.launch {
            val report = LyricsBackupManager.restoreEntries(context, entries, force = force)
            undoEntries = withContext(Dispatchers.IO) {
                batchId?.let { LyricsBackupStore.entriesForBatch(context, it) }.orEmpty()
            }
            if (!force && report.changedEntries.isNotEmpty()) {
                firstReport = prior?.let { mergeReports(it, report) } ?: report
                conflictEntries = report.changedEntries
            } else {
                lastReport = prior?.let { mergeReports(it, report) } ?: report
            }
        }
    }

    restoreRequest?.let { entries ->
        AlertDialog(
            onDismissRequest = { restoreRequest = null },
            title = { Text(stringResource(R.string.restore_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.restore_confirm_message,
                        entries.size
                    )
                )
            },
            confirmButton = {
                Button(onClick = {
                    restoreRequest = null
                    runRestore(entries, force = false, prior = null)
                }) {
                    Text(stringResource(R.string.undo_batch))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { restoreRequest = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    conflictEntries?.let { changed ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.restore_conflict_title)) },
            text = { Text(stringResource(R.string.restore_conflict_message, changed.size)) },
            confirmButton = {
                Button(onClick = {
                    conflictEntries = null
                    runRestore(changed, force = true, prior = firstReport)
                    firstReport = null
                }) {
                    Text(stringResource(R.string.restore_anyway))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    lastReport = firstReport
                    firstReport = null
                    conflictEntries = null
                }) {
                    Text(stringResource(R.string.skip_changed))
                }
            }
        )
    }

    lastReport?.let { report ->
        AlertDialog(
            onDismissRequest = { lastReport = null },
            title = { Text(stringResource(R.string.restore_report_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.restore_report_body,
                        report.restored,
                        report.changed,
                        report.missing,
                        report.failed
                    )
                )
            },
            confirmButton = {
                Button(onClick = { lastReport = null }) {
                    Text(stringResource(R.string.ok))
                }
            }
        )
    }
}

private fun mergeReports(first: RestoreReport, second: RestoreReport): RestoreReport =
    RestoreReport(
        restored = first.restored + second.restored,
        changed = second.changed,
        missing = first.missing + second.missing,
        failed = first.failed + second.failed,
        changedEntries = second.changedEntries,
    )

enum class UiState {
    Warning, LegacyPrompt, Pending, Done, RateLimited, Cancelled
}