package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.domain.Maintenance
import com.moneymanager.humanreadable.HumanReadable
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.components.SettingsSectionCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Duration

private enum class MaintenanceOperation {
    REINDEX,
    VACUUM,
    ANALYZE,
}

private data class MaintenanceState(
    val runningOperation: MaintenanceOperation? = null,
    val lastResults: Map<MaintenanceOperation, Duration> = emptyMap(),
    val error: String? = null,
)

@Composable
private fun AutoSizeText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge,
    maxFontSize: Int = 14,
    minFontSize: Int = 8,
) {
    BoxWithConstraints(modifier = modifier) {
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current

        // Convert maxWidth to pixels
        val maxWidthPx = with(density) { maxWidth.toPx() }

        // Find the optimal font size
        var fontSize = maxFontSize
        while (fontSize >= minFontSize) {
            val textLayoutResult =
                textMeasurer.measure(
                    text = text,
                    style = style.copy(fontSize = fontSize.sp),
                )

            if (textLayoutResult.size.width <= maxWidthPx) {
                break
            }
            fontSize -= 1
        }

        Text(
            text = text,
            style = style.copy(fontSize = fontSize.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Reindex, vacuum and analyze, the materialized view refreshes, and the size breakdown. */
@Composable
internal fun MaintenanceCard(
    maintenance: Maintenance,
    showSizeBreakdown: Boolean,
    onShowDbSizeBreakdown: () -> Unit,
) {
    val scope = rememberSchemaAwareCoroutineScope()
    var maintenanceState by remember { mutableStateOf(MaintenanceState()) }

    SettingsSectionCard(title = "Maintenance") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MaintenanceOperation.entries.forEach { operation ->
                MaintenanceButton(
                    modifier = Modifier.weight(1f),
                    operation = operation,
                    isRunning = maintenanceState.runningOperation == operation,
                    isDisabled = maintenanceState.runningOperation != null,
                    lastDuration = maintenanceState.lastResults[operation],
                    onClick = {
                        maintenanceState =
                            maintenanceState.copy(
                                runningOperation = operation,
                                error = null,
                            )
                        scope.launch {
                            try {
                                val duration =
                                    when (operation) {
                                        MaintenanceOperation.REINDEX -> {
                                            maintenance.reindex()
                                        }

                                        MaintenanceOperation.VACUUM -> {
                                            maintenance.vacuum()
                                        }

                                        MaintenanceOperation.ANALYZE -> {
                                            maintenance.analyze()
                                        }
                                    }
                                maintenanceState =
                                    maintenanceState.copy(
                                        runningOperation = null,
                                        lastResults = maintenanceState.lastResults + (operation to duration),
                                    )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (expected: Exception) {
                                maintenanceState =
                                    maintenanceState.copy(
                                        runningOperation = null,
                                        error = "${operation.name} failed: ${expected.message}",
                                    )
                            }
                        }
                    },
                )
            }
        }

        maintenanceState.error?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        MaterializedViewRefresh(maintenance, scope, maintenanceState.runningOperation == null)

        if (showSizeBreakdown) {
            OutlinedButton(
                onClick = onShowDbSizeBreakdown,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Database size breakdown…")
            }
        }
    }
}

@Composable
private fun MaterializedViewRefresh(
    maintenance: Maintenance,
    scope: CoroutineScope,
    isMaintenanceIdle: Boolean,
) {
    // Refresh Materialized Views
    var isRefreshingViews by remember { mutableStateOf(false) }
    var isFullRefreshingViews by remember { mutableStateOf(false) }
    var refreshViewsError by remember { mutableStateOf<String?>(null) }
    var incrementalRefreshDuration by remember { mutableStateOf<Duration?>(null) }
    var fullRefreshDuration by remember { mutableStateOf<Duration?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                OutlinedButton(
                    onClick = {
                        isRefreshingViews = true
                        refreshViewsError = null
                        scope.launch {
                            try {
                                incrementalRefreshDuration = maintenance.refreshMaterializedViews()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (expected: Exception) {
                                refreshViewsError = "Incremental refresh failed: ${expected.message}"
                            } finally {
                                isRefreshingViews = false
                            }
                        }
                    },
                    enabled = !isRefreshingViews && !isFullRefreshingViews && isMaintenanceIdle,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isRefreshingViews) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Incremental Refresh")
                    }
                }
                Text(
                    text = incrementalRefreshDuration?.let { formatDuration(it) } ?: "-",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                OutlinedButton(
                    onClick = {
                        isFullRefreshingViews = true
                        refreshViewsError = null
                        scope.launch {
                            try {
                                fullRefreshDuration = maintenance.fullRefreshMaterializedViews()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (expected: Exception) {
                                refreshViewsError = "Full refresh failed: ${expected.message}"
                            } finally {
                                isFullRefreshingViews = false
                            }
                        }
                    },
                    enabled = !isRefreshingViews && !isFullRefreshingViews && isMaintenanceIdle,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isFullRefreshingViews) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Full Refresh")
                    }
                }
                Text(
                    text = fullRefreshDuration?.let { formatDuration(it) } ?: "-",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        refreshViewsError?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun MaintenanceButton(
    operation: MaintenanceOperation,
    isRunning: Boolean,
    isDisabled: Boolean,
    lastDuration: Duration?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OutlinedButton(
            onClick = onClick,
            enabled = !isDisabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isRunning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                AutoSizeText(
                    text = operation.name,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        Text(
            text = lastDuration?.let { formatDuration(it) } ?: "-",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

private fun formatDuration(duration: Duration): String = HumanReadable.duration(duration)
