package pl.lambada.songsync.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import pl.lambada.songsync.R
import pl.lambada.songsync.data.UserSettingsController
import pl.lambada.songsync.ui.screens.settings.components.BackupLyricsSwitch
import pl.lambada.songsync.util.LyricsBackupAction
import pl.lambada.songsync.util.LyricsBackupEntry
import pl.lambada.songsync.util.LyricsBackupManager
import pl.lambada.songsync.util.LyricsBackupMode
import pl.lambada.songsync.util.LyricsBackupStore
import pl.lambada.songsync.util.RestoreReport
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class RestoreRequest(
    val entries: List<LyricsBackupEntry>,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupsScreen(
    onBack: () -> Unit,
    userSettingsController: UserSettingsController,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var entries by remember { mutableStateOf<List<LyricsBackupEntry>>(emptyList()) }
    var totalBytes by remember { mutableStateOf(0L) }
    var loaded by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var expandedBatch by remember { mutableStateOf<String?>(null) }

    var restoreRequest by remember { mutableStateOf<RestoreRequest?>(null) }
    var conflictEntries by remember { mutableStateOf<List<LyricsBackupEntry>?>(null) }
    var firstReport by remember { mutableStateOf<RestoreReport?>(null) }
    var lastReport by remember { mutableStateOf<RestoreReport?>(null) }
    var deleteBatchId by remember { mutableStateOf<String?>(null) }
    var deleteAllRequested by remember { mutableStateOf(false) }

    LaunchedEffect(refresh) {
        val loadedEntries = LyricsBackupStore.list(context)
        entries = loadedEntries
        totalBytes = LyricsBackupStore.totalBytes(context)
        loaded = true
    }

    fun startRestore(request: RestoreRequest) {
        restoreRequest = null
        scope.launch {
            val report = LyricsBackupManager.restoreEntries(context, request.entries, force = false)
            refresh++
            if (report.changedEntries.isNotEmpty()) {
                firstReport = report
                conflictEntries = report.changedEntries
            } else {
                lastReport = report
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.lyrics_backups)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item {
                BackupLyricsSwitch(
                    selected = userSettingsController.backupLyricsBeforeOverwrite,
                    onToggle = userSettingsController::updateBackupLyricsBeforeOverwrite
                )
            }
            if (!userSettingsController.backupLyricsBeforeOverwrite) {
                item {
                    Text(
                        text = stringResource(R.string.backups_disabled_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp)
                    )
                }
            }
            item { Spacer(modifier = Modifier.height(8.dp)) }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (entries.isEmpty()) {
                            stringResource(R.string.no_backups)
                        } else {
                            stringResource(
                                R.string.backups_summary,
                                entries.size,
                                formatBytes(totalBytes)
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (entries.isNotEmpty()) {
                        TextButton(onClick = { deleteAllRequested = true }) {
                            Text(text = stringResource(R.string.delete_all_backups))
                        }
                    }
                }
            }
            if (!loaded) {
                item {
                    Text(
                        text = stringResource(R.string.please_do_not_close_the_app_this_may_take_a_while),
                        modifier = Modifier.padding(22.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            val batches = entries.groupBy { it.batchId }.toList()
            batches.forEach { (batchId, batchEntries) ->
                val first = batchEntries.first()
                item(key = "batch-$batchId") {
                    val expanded = expandedBatch == batchId
                    val dateText = remember(first.createdAt) {
                        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(first.createdAt))
                    }
                    val isSingle = batchId.startsWith(LyricsBackupManager.SINGLE_BATCH_PREFIX)
                    val isRestoreSafety = batchId.startsWith(LyricsBackupManager.RESTORE_SAFETY_PREFIX)
                    val isConversion = batchId.startsWith(LyricsBackupManager.CONVERSION_BATCH_PREFIX)
                    val title = when {
                        isSingle -> first.songTitle?.takeIf { it.isNotBlank() }
                            ?: first.songPath.substringAfterLast('/')
                        isRestoreSafety -> stringResource(R.string.restore_safety_batch_title, dateText)
                        isConversion -> stringResource(R.string.conversion_batch_title, dateText)
                        else -> stringResource(R.string.backup_batch_title, dateText)
                    }
                    val subtitle = if (isSingle) {
                        stringResource(R.string.backup_single_title, dateText) + " • " +
                            stringResource(
                                when (first.mode) {
                                    LyricsBackupMode.LRC -> R.string.backup_mode_lrc
                                    LyricsBackupMode.EMBEDDED -> R.string.backup_mode_embedded
                                }
                            ) + " • " +
                            backupActionText(first)
                    } else {
                        val songsCount = batchEntries.map { it.songPath }.distinct().size
                        pluralStringResource(
                            R.plurals.songs_count,
                            songsCount,
                            songsCount
                        )
                    }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 4.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        expandedBatch = if (expanded) null else batchId
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = if (expanded) Icons.Default.KeyboardArrowDown
                                    else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = {
                                    startRestore(RestoreRequest(batchEntries))
                                }) {
                                    Text(text = stringResource(
                                        if (isSingle) R.string.restore else R.string.restore_all
                                    ))
                                }
                                TextButton(onClick = { deleteBatchId = batchId }) {
                                    Text(text = stringResource(R.string.delete_backups))
                                }
                            }
                        }
                    }
                }
                if (expandedBatch == batchId) {
                    items(batchEntries, key = { it.id }) { entry ->
                        BackupEntryRow(
                            entry = entry,
                            onRestore = { startRestore(RestoreRequest(listOf(entry))) },
                            onDelete = {
                                scope.launch {
                                    LyricsBackupStore.delete(context, listOf(entry.id))
                                    refresh++
                                }
                            }
                        )
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    restoreRequest?.let { request ->
        AlertDialog(
            onDismissRequest = { restoreRequest = null },
            title = { Text(stringResource(R.string.restore_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.restore_confirm_message,
                        request.entries.size
                    )
                )
            },
            confirmButton = {
                Button(onClick = { startRestore(request) }) {
                    Text(stringResource(R.string.restore))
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
            text = {
                Text(stringResource(R.string.restore_conflict_message, changed.size))
            },
            confirmButton = {
                Button(onClick = {
                    val previous = firstReport
                    val toForce = changed
                    conflictEntries = null
                    firstReport = null
                    scope.launch {
                        val forced = LyricsBackupManager.restoreEntries(context, toForce, force = true)
                        lastReport = if (previous != null) combineReports(previous, forced) else forced
                        refresh++
                    }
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

    deleteBatchId?.let { batchId ->
        AlertDialog(
            onDismissRequest = { deleteBatchId = null },
            title = { Text(stringResource(R.string.delete_backups)) },
            text = { Text(stringResource(R.string.delete_batch_backups_confirm)) },
            confirmButton = {
                Button(onClick = {
                    deleteBatchId = null
                    scope.launch {
                        LyricsBackupStore.deleteBatch(context, batchId)
                        refresh++
                    }
                }) {
                    Text(stringResource(R.string.delete_backups))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { deleteBatchId = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (deleteAllRequested) {
        AlertDialog(
            onDismissRequest = { deleteAllRequested = false },
            title = { Text(stringResource(R.string.delete_all_backups)) },
            text = { Text(stringResource(R.string.delete_all_backups_confirm)) },
            confirmButton = {
                Button(onClick = {
                    deleteAllRequested = false
                    scope.launch {
                        LyricsBackupStore.deleteAll(context)
                        expandedBatch = null
                        refresh++
                    }
                }) {
                    Text(stringResource(R.string.delete_all_backups))
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { deleteAllRequested = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun BackupEntryRow(
    entry: LyricsBackupEntry,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 16.dp, top = 2.dp, bottom = 2.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.songTitle?.takeIf { it.isNotBlank() }
                        ?: entry.songPath.substringAfterLast('/'),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!entry.artist.isNullOrBlank()) {
                    Text(
                        text = entry.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = stringResource(
                        when (entry.mode) {
                            LyricsBackupMode.LRC -> R.string.backup_mode_lrc
                            LyricsBackupMode.EMBEDDED -> R.string.backup_mode_embedded
                        }
                    ) + " • " + backupActionText(entry),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onRestore) {
                Text(text = stringResource(R.string.restore))
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.delete)
                )
            }
        }
    }
}

@Composable
private fun backupActionText(entry: LyricsBackupEntry): String = stringResource(
    when {
        entry.lrcDeleted -> R.string.backup_action_lrc_deleted
        entry.action == LyricsBackupAction.REPLACED -> R.string.backup_action_replace
        else -> R.string.backup_action_created
    }
)

private fun combineReports(first: RestoreReport, forced: RestoreReport): RestoreReport =
    RestoreReport(
        restored = first.restored + forced.restored,
        changed = forced.changed,
        missing = first.missing + forced.missing,
        failed = first.failed + forced.failed,
        changedEntries = forced.changedEntries,
    )

private fun formatBytes(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024.0
    return when {
        bytes >= mb -> String.format(Locale.getDefault(), "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.getDefault(), "%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}
