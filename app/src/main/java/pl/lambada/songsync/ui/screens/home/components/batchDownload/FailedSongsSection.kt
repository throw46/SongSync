package pl.lambada.songsync.ui.screens.home.components.batchDownload

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pl.lambada.songsync.R
import pl.lambada.songsync.util.FailedSong

/**
 * Lists each failed batch song with artist and failure reason.
 * Meant to sit inside an already scrollable dialog column.
 */
@Composable
fun FailedSongsSection(
    failedSongs: List<FailedSong>,
    modifier: Modifier = Modifier,
) {
    if (failedSongs.isEmpty()) return
    Column(modifier = modifier) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.failed_songs_header, failedSongs.size),
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        val unknown = stringResource(R.string.unknown)
        failedSongs.forEach { failure ->
            val title = failure.song.title?.takeIf { it.isNotBlank() } ?: unknown
            val artist = failure.song.artist?.takeIf { it.isNotBlank() }
            Text(
                text = if (artist != null) "$title — $artist" else title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (failure.reason.isNotBlank()) {
                Text(
                    text = failure.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
