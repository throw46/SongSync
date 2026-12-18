package pl.lambada.songsync.ui.screens.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.lambada.songsync.R
import pl.lambada.songsync.domain.model.Song
import pl.lambada.songsync.ui.components.SwitchItem
import pl.lambada.songsync.ui.screens.home.HomeViewModel
import pl.lambada.songsync.util.LyricsBackupEntry
import pl.lambada.songsync.util.LyricsBackupManager
import pl.lambada.songsync.util.LyricsBackupStore
import pl.lambada.songsync.util.RestoreReport

private enum class EmbedUiState { Warning, Running, Done }

@Composable
fun EmbedLrcFilesDialog(
    viewModel: HomeViewModel,
    songs: List<Song>,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var uiState by rememberSaveable { mutableStateOf(EmbedUiState.Warning) }
    var removedCount by rememberSaveable { mutableIntStateOf(0) }
    var keptCount by rememberSaveable { mutableIntStateOf(0) }
    var skippedCount by rememberSaveable { mutableIntStateOf(0) }
    var failedCount by rememberSaveable { mutableIntStateOf(0) }
    var batchId by rememberSaveable { mutableStateOf<String?>(null) }
    var undoEntries by remember { mutableStateOf<List<LyricsBackupEntry>>(emptyList()) }
    var restoreRequest by remember { mutableStateOf<List<LyricsBackupEntry>?>(null) }
    var conflictEntries by remember { mutableStateOf<List<LyricsBackupEntry>?>(null) }
    var pendingReport by remember { mutableStateOf<RestoreReport?>(null) }
    var reportBeforeConflict by remember { mutableStateOf<RestoreReport?>(null) }

    val showDeleteLrc = viewModel.userSettingsController.deleteLrcAfterEmbedding

    LaunchedEffect(uiState, batchId) {
        undoEntries = if (uiState == EmbedUiState.Done && batchId != null) {
            withContext(Dispatchers.IO) {
                LyricsBackupStore.entriesForBatch(context, batchId!!)
            }
        } else {
            emptyList()
        }
    }

    val startEmbed = remember {
        {
            viewModel.embedLrcFiles(
                context = context,
                songs = songs,
                onProgressUpdate = { removed, kept, skipped, failed ->
                    if (uiState == EmbedUiState.Running) {
                        removedCount = removed
                        keptCount = kept
                        skippedCount = skipped
                        failedCount = failed
                    }
                },
                onComplete = { completedBatchId ->
                    if (uiState == EmbedUiState.Running) {
                        batchId = completedBatchId
                        uiState = EmbedUiState.Done
                        viewModel.refreshLyricsStatus()
                    }
                }
            )
        }
    }

    when (uiState) {
        EmbedUiState.Warning -> AlertDialog(
            onDismissRequest = onDone,
            title = { Text(stringResource(R.string.embed_lrc_warning_title)) },
            text = {
                Column {
                    Text(
                        text = pluralStringResource(
                            R.plurals.embed_lrc_warning_message,
                            songs.size,
                            songs.size
                        )
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    SwitchItem(
                        label = stringResource(R.string.delete_lrc_after_embedding),
                        selected = showDeleteLrc,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50f))
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        innerPaddingValues = PaddingValues(
                            top = 8.dp,
                            start = 18.dp,
                            end = 10.dp,
                            bottom = 8.dp
                        )
                    ) {
                        viewModel.userSettingsController.updateDeleteLrcAfterEmbedding(!showDeleteLrc)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.delete_lrc_after_embedding_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    uiState = EmbedUiState.Running
                    startEmbed()
                }) {
                    Text(stringResource(R.string.yes))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = onDone) {
                    Text(stringResource(R.string.no))
                }
            }
        )

        EmbedUiState.Running -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.embed_lrc_progress_title)) },
            text = {
                Column {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(
                            R.string.embed_lrc_progress_summary,
                            removedCount,
                            keptCount,
                            skippedCount,
                            failedCount
                        )
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                OutlinedButton(onClick = {
                    viewModel.cancelEmbedLrcFiles()
                    viewModel.refreshLyricsStatus()
                    onDone()
                }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )

        EmbedUiState.Done -> AlertDialog(
            onDismissRequest = onDone,
            title = { Text(stringResource(R.string.embed_lrc_done_title)) },
            text = {
                Text(
                    text = stringResource(
                        R.string.embed_lrc_progress_summary,
                        removedCount,
                        keptCount,
                        skippedCount,
                        failedCount
                    )
                )
            },
            confirmButton = {
                if (undoEntries.isNotEmpty()) {
                    Button(onClick = { restoreRequest = undoEntries }) {
                        Text(stringResource(R.string.undo_batch))
                    }
                } else {
                    Button(onClick = onDone) {
                        Text(stringResource(R.string.close))
                    }
                }
            },
            dismissButton = {
                if (undoEntries.isNotEmpty()) {
                    OutlinedButton(onClick = onDone) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        )
    }

    fun runRestore(entries: List<LyricsBackupEntry>, force: Boolean, prior: RestoreReport?) {
        scope.launch {
            val report = LyricsBackupManager.restoreEntries(context, entries, force = force)
            val merged = if (prior != null) mergeReports(prior, report) else report
            undoEntries = withContext(Dispatchers.IO) {
                batchId?.let { LyricsBackupStore.entriesForBatch(context, it) }.orEmpty()
            }
            viewModel.refreshLyricsStatus()
            if (!force && report.changedEntries.isNotEmpty()) {
                reportBeforeConflict = merged
                conflictEntries = report.changedEntries
            } else {
                pendingReport = merged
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
                        entries.map { it.songPath }.distinct().size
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
                    runRestore(changed, force = true, prior = reportBeforeConflict)
                    reportBeforeConflict = null
                }) {
                    Text(stringResource(R.string.restore_anyway))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    conflictEntries = null
                    pendingReport = reportBeforeConflict
                    reportBeforeConflict = null
                }) {
                    Text(stringResource(R.string.skip_changed))
                }
            }
        )
    }

    pendingReport?.let { report ->
        AlertDialog(
            onDismissRequest = { pendingReport = null },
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
                Button(onClick = { pendingReport = null }) {
                    Text(stringResource(R.string.close))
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
        changedEntries = second.changedEntries
    )
