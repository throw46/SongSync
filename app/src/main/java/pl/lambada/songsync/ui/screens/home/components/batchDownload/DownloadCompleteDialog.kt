package pl.lambada.songsync.ui.screens.home.components.batchDownload

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import pl.lambada.songsync.R
import pl.lambada.songsync.util.FailedSong

@Composable
fun DownloadCompleteDialog(
    successCount: Int,
    noLyricsCount: Int,
    failedCount: Int,
    skippedCount: Int,
    failedSongs: List<FailedSong> = emptyList(),
    onRetryFailed: () -> Unit = {},
    canUndo: Boolean = false,
    onUndo: () -> Unit = {},
    onDismiss: () -> Unit
) {
    AlertDialog(
        title = {
            Text(text = stringResource(id = R.string.batch_download_lyrics))
        },
        text = {
            Column(modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) {
                Text(text = stringResource(R.string.download_complete))
                Text(text = stringResource(R.string.success, successCount))
                Text(text = stringResource(R.string.no_lyrics, noLyricsCount))
                Text(text = stringResource(R.string.failed, failedCount))
                Text(text = stringResource(R.string.skipped, skippedCount))
                FailedSongsSection(failedSongs = failedSongs)
            }
        },
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.ok))
            }
        },
        dismissButton = if (canUndo || failedSongs.isNotEmpty()) {
            {
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = androidx.compose.ui.Alignment.End
                ) {
                    if (failedSongs.isNotEmpty()) {
                        OutlinedButton(onClick = onRetryFailed) {
                            Text(text = stringResource(id = R.string.retry_failed_songs, failedSongs.size))
                        }
                    }
                    if (canUndo) {
                        OutlinedButton(onClick = onUndo) {
                            Text(text = stringResource(id = R.string.undo_batch))
                        }
                    }
                }
            }
        } else null
    )
}
