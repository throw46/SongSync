package pl.lambada.songsync.ui.screens.settings.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import pl.lambada.songsync.R
import pl.lambada.songsync.util.ProviderHealthRegistry

@Composable
fun ProviderHealthEntry(onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(id = R.string.provider_health),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = stringResource(id = R.string.provider_health_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null
            )
        }
    }
}

@Composable
fun ProviderHealthDialog(onDismiss: () -> Unit) {
    var refresh by remember { mutableIntStateOf(0) }
    val snapshots = remember(refresh) { ProviderHealthRegistry.snapshot() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_health)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(
                        if (ProviderHealthRegistry.backoffEnabled) R.string.provider_health_note
                        else R.string.provider_backoff_disabled_note
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                snapshots.forEach { snapshot ->
                    Text(
                        text = snapshot.provider.displayName,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = when {
                            snapshot.successes == 0 && snapshot.notFound == 0 && snapshot.failures == 0 ->
                                stringResource(R.string.provider_health_never)
                            snapshot.cooldownRemainingMs > 0L ->
                                stringResource(
                                    R.string.provider_health_cooling,
                                    ((snapshot.cooldownRemainingMs + 999L) / 1000L).toInt()
                                )
                            snapshot.consecutiveFailures > 0 ->
                                stringResource(R.string.provider_health_failed)
                            else -> stringResource(R.string.provider_health_ok)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (snapshot.cooldownRemainingMs > 0L || snapshot.consecutiveFailures > 0)
                            MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(
                            R.string.provider_health_stats,
                            snapshot.successes,
                            snapshot.notFound,
                            snapshot.failures,
                            snapshot.lastLatencyMs ?: 0L
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!snapshot.lastError.isNullOrBlank()) {
                        Text(
                            text = snapshot.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ProviderHealthRegistry.resetCooldowns()
                refresh++
            }) {
                Text(stringResource(R.string.provider_health_reset))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}
