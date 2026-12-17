package pl.lambada.songsync.ui.screens.lyricsFetch.components

import android.media.AudioManager
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import pl.lambada.songsync.R
import pl.lambada.songsync.util.parseLyrics

private data class TimedLine(val timeMs: Long, val text: String)

private fun parseTimedLines(lyrics: String): List<TimedLine> =
    parseLyrics(lyrics).mapNotNull { (timestamp, text) ->
        val minute = timestamp.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
        val secondsPart = timestamp.substringAfter(':', "")
        val seconds = secondsPart.substringBefore('.').toLongOrNull() ?: return@mapNotNull null
        val fraction = secondsPart.substringAfter('.', "").padEnd(3, '0').take(3)
        val fractionMs = fraction.toLongOrNull() ?: 0L
        TimedLine(minute * 60_000L + seconds * 1_000L + fractionMs, text)
    }.sortedBy { it.timeMs }

private fun formatMs(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}

@Composable
fun LyricsPreviewDialog(
    lyrics: String,
    offset: Int,
    onSetOffset: (Int) -> Unit,
    audioFilePath: String?,
    onDismiss: () -> Unit,
) {
    val lines = remember(lyrics) { parseTimedLines(lyrics) }
    val lastLineMs = lines.lastOrNull()?.timeMs ?: 0L

    var positionMs by remember { mutableLongStateOf(0L) }
    var mediaPlayer by remember(audioFilePath) { mutableStateOf<MediaPlayer?>(null) }
    var isPrepared by remember(audioFilePath) { mutableStateOf(false) }
    var isPlaying by remember(audioFilePath) { mutableStateOf(false) }
    var playerDurationMs by remember(audioFilePath) { mutableLongStateOf(0L) }

    DisposableEffect(audioFilePath) {
        val path = audioFilePath
        if (path.isNullOrBlank()) {
            mediaPlayer = null
            isPrepared = false
            onDispose { }
        } else {
            val player = MediaPlayer()
            var released = false
            try {
                player.setAudioStreamType(AudioManager.STREAM_MUSIC)
                player.setDataSource(path)
                player.setOnPreparedListener {
                    if (!released) {
                        isPrepared = true
                        playerDurationMs = it.duration.toLong().coerceAtLeast(0L)
                    }
                }
                player.setOnCompletionListener {
                    isPlaying = false
                    runCatching { it.seekTo(0) }
                    positionMs = 0L
                }
                player.setOnErrorListener { _, _, _ ->
                    isPrepared = false
                    isPlaying = false
                    true
                }
                player.prepareAsync()
                mediaPlayer = player
            } catch (e: Exception) {
                runCatching { player.release() }
                mediaPlayer = null
                isPrepared = false
            }
            onDispose {
                released = true
                isPlaying = false
                runCatching { player.stop() }
                runCatching { player.release() }
                mediaPlayer = null
            }
        }
    }

    LaunchedEffect(isPlaying, mediaPlayer) {
        val player = mediaPlayer
        while (isActive && isPlaying && player != null) {
            val current = runCatching { player.currentPosition.toLong() }.getOrDefault(positionMs)
            positionMs = current.coerceAtLeast(0L)
            delay(100L)
        }
    }

    val sliderMax = maxOf(lastLineMs, playerDurationMs, 1000L)
    val safePosition = positionMs.coerceIn(0L, sliderMax)
    val currentLineIndex = lines.indexOfLast { it.timeMs <= safePosition }.coerceAtLeast(0)
    val listState = rememberLazyListState()

    LaunchedEffect(lines, currentLineIndex) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(currentLineIndex.coerceIn(0, lines.lastIndex))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.preview_lyrics)) },
        text = {
            Column {
                if (lines.isEmpty()) {
                    Text(
                        text = stringResource(R.string.preview_no_timestamps),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = stringResource(
                            R.string.preview_position,
                            formatMs(safePosition),
                            formatMs(sliderMax)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (!audioFilePath.isNullOrBlank()) {
                            IconButton(
                                enabled = isPrepared,
                                onClick = {
                                    val player = mediaPlayer ?: return@IconButton
                                    if (isPlaying) {
                                        runCatching { player.pause() }
                                        isPlaying = false
                                        positionMs = runCatching { player.currentPosition.toLong() }
                                            .getOrDefault(positionMs)
                                    } else {
                                        runCatching {
                                            if (safePosition >= playerDurationMs - 500L) {
                                                positionMs = 0L
                                            }
                                            player.seekTo(positionMs.toInt())
                                            player.start()
                                            isPlaying = true
                                        }.onFailure { isPlaying = false }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = stringResource(
                                        if (isPlaying) R.string.pause_preview else R.string.play_preview
                                    )
                                )
                            }
                        }
                        Slider(
                            value = safePosition.toFloat(),
                            onValueChange = { positionMs = it.toLong() },
                            onValueChangeFinished = {
                                if (isPrepared) {
                                    runCatching { mediaPlayer?.seekTo(positionMs.toInt()) }
                                }
                            },
                            valueRange = 0f..sliderMax.toFloat(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (audioFilePath.isNullOrBlank()) {
                        Text(
                            text = stringResource(R.string.preview_no_audio),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                    ) {
                        itemsIndexed(lines) { index, line ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = formatMs(line.timeMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(44.dp)
                                )
                                Text(
                                    text = line.text.ifBlank { "♪" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (index == currentLineIndex) FontWeight.Bold else FontWeight.Normal,
                                    color = if (index == currentLineIndex) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(onClick = { onSetOffset(offset - 100) }) {
                        Text(stringResource(R.string.preview_offset_minus))
                    }
                    Text(
                        text = (if (offset >= 0) "+" else "") + "${offset / 1000.0}s",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.width(64.dp)
                    )
                    TextButton(onClick = { onSetOffset(offset + 100) }) {
                        Text(stringResource(R.string.preview_offset_plus))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}
