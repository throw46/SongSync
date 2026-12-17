package pl.lambada.songsync.ui.screens.lyricsFetch.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.lambada.songsync.R
import pl.lambada.songsync.domain.model.ProviderLyricsResult
import pl.lambada.songsync.util.ProviderHealthRegistry

private val TIMESTAMP_LINE = Regex("^\\[\\d+:\\d{2}")

/**
 * Results of the "All providers" check: one card per provider, updated live as each search + lyrics
 * lookup completes. Providers with timed lyrics are tappable and open the normal preview/save/embed UI.
 */
@Composable
fun AllProvidersContent(
    results: List<ProviderLyricsResult>,
    onSelect: (ProviderLyricsResult) -> Unit,
    onEdit: () -> Unit,
    onRefresh: () -> Unit,
) {
    val doneCount = results.count { !it.pending }
    val foundCount = results.count { it.hasLyrics }
    val allDone = doneCount == results.size

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "All providers",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = when {
                !allDone -> "Checking $doneCount of ${results.size}… $foundCount with lyrics"
                foundCount == 0 -> "No provider has timed lyrics for this song"
                else -> "$foundCount of ${results.size} providers have lyrics — tap one to use it"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            results.forEach { result ->
                ProviderResultCard(result = result, onSelect = { onSelect(result) })
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onEdit) {
                Text(text = stringResource(id = R.string.edit))
            }
            OutlinedButton(onClick = onRefresh) {
                Text(text = "Refresh")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun ProviderResultCard(
    result: ProviderLyricsResult,
    onSelect: () -> Unit,
) {
    val enabled = result.hasLyrics
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onSelect),
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = result.provider.displayName,
                    style = MaterialTheme.typography.titleSmall,
                )
                if (result.provider.hasWordByWord) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant)
                            .size(14.dp)
                    ) {
                        Text(
                            text = "W",
                            color = MaterialTheme.colorScheme.background,
                            style = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                when {
                    result.pending -> CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )

                    result.hasLyrics -> Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )

                    else -> Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = if (isNeutralProviderError(result.error))
                            MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(3.dp))

            when {
                result.pending -> Text(
                    text = "Searching…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                result.hasLyrics -> {
                    val lyrics = result.lyrics.orEmpty()
                    val lineCount = lyricLineCount(lyrics)
                    Text(
                        text = buildString {
                            append("$lineCount lines")
                            append(if (result.provider.hasWordByWord) " · word-by-word" else " · line-synced")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val snippet = firstLyricSnippet(lyrics)
                    if (snippet.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = snippet,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                result.songInfo != null -> Text(
                    text = "Song matched, but no timed lyrics",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> Text(
                    text = result.error ?: "No match",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isNeutralProviderError(result.error))
                        MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun isNeutralProviderError(error: String?): Boolean =
    error == "No match" || error == "No timed lyrics" ||
        error == ProviderHealthRegistry.COOLING_DOWN_ERROR

private fun lyricLineCount(lyrics: String): Int =
    lyrics.lineSequence().count { TIMESTAMP_LINE.containsMatchIn(it.trim()) }

private fun firstLyricSnippet(lyrics: String): String =
    lyrics.lineSequence()
        .firstOrNull { TIMESTAMP_LINE.containsMatchIn(it.trim()) }
        ?.replace(Regex("\\[[^\\]]*\\]"), "")
        ?.replace(Regex("<[^>]*>"), "")
        ?.trim()
        ?.removePrefix("v1:")
        ?.removePrefix("v2:")
        ?.trim()
        .orEmpty()
