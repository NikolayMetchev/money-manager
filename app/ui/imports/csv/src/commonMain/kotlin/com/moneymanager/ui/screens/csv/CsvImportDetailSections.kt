package com.moneymanager.ui.screens.csv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvImportHistoryEvent
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.util.displayDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val logger = Logger.withTag("CsvImportDetailScreen")

internal const val DELETE_BLOCKED_REASON =
    "This file can't be deleted: the history of what it imported names it. Unimport removes what it imported and keeps the file as ignored."

/** Back, and what can be done with the file. */
@Composable
internal fun CsvImportActions(
    import: CsvImport?,
    hasRows: Boolean,
    isDeleting: Boolean,
    canApplyStrategy: Boolean,
    canEnterManually: Boolean,
    deleteBlockedByHistory: Boolean?,
    onBack: () -> Unit,
    onManualEntry: () -> Unit,
    onCreateStrategy: () -> Unit,
    onApplyStrategy: () -> Unit,
    onReimport: () -> Unit,
    onUnimport: () -> Unit,
    onDelete: () -> Unit,
) {
    // Header with back button
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack) {
            Text("< Back")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canEnterManually) {
                TextButton(
                    onClick = onManualEntry,
                    enabled = !isDeleting,
                    modifier = Modifier.testTag("manual-entry-button"),
                ) {
                    Text(text = "Manual entry…", color = MaterialTheme.colorScheme.primary)
                }
            }
            TextButton(
                onClick = onCreateStrategy,
                enabled = !isDeleting && import != null,
            ) {
                Text(
                    text = "Create Strategy",
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            TextButton(
                onClick = onApplyStrategy,
                enabled = !isDeleting && canApplyStrategy,
            ) {
                Text(
                    text = "Apply Strategy",
                    color =
                        if (canApplyStrategy) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                )
            }
            TextButton(
                onClick = onReimport,
                enabled = !isDeleting && import?.lastAppliedStrategyId != null && hasRows,
            ) {
                Text(
                    text = "Re-import",
                    color =
                        if (import?.lastAppliedStrategyId != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                )
            }
            TextButton(
                onClick = onUnimport,
                enabled = !isDeleting && import?.lastAppliedAt != null,
            ) {
                Text(
                    text = "Unimport",
                    color =
                        if (import?.lastAppliedAt != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                )
            }
            TextButton(
                onClick = onDelete,
                enabled = !isDeleting && deleteBlockedByHistory == false,
            ) {
                Text(
                    text = "Delete",
                    color =
                        if (deleteBlockedByHistory == false) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                )
            }
        }
    }
    if (deleteBlockedByHistory == true) {
        Text(
            text = DELETE_BLOCKED_REASON,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** What the last import of this file did. */
@Composable
internal fun ImportResultMessages(
    importSuccessMessage: String?,
    importFailedRows: List<String>,
) {
    // Show import result message
    importSuccessMessage?.let { message ->
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }

    // Show failed rows in scrollable container
    if (importFailedRows.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Failed rows (${importFailedRows.size}):",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 150.dp)
                    .verticalScroll(rememberScrollState()),
        ) {
            importFailedRows.forEach { errorLine ->
                Text(
                    text = errorLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
internal fun CsvImportFileInfo(
    currentImport: CsvImport,
    history: List<CsvImportHistoryEvent>,
) {
    // File info header
    Column {
        Text(
            text = currentImport.originalFileName,
            style = MaterialTheme.typography.headlineSmall,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row {
            Text(
                text = "${currentImport.rowCount} rows",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = "${currentImport.columnCount} columns",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "Added: ${currentImport.importTimestamp.displayDateTime()}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        currentImport.lastAppliedAt?.let { lastAppliedAt ->
            Text(
                text =
                    buildString {
                        if (currentImport.applicationCount > 1) {
                            append("Latest import: ")
                        } else {
                            append("Imported: ")
                        }
                        append(lastAppliedAt.displayDateTime())
                        currentImport.lastAppliedStrategyName
                            ?.takeIf(String::isNotBlank)
                            ?.let { strategyName ->
                                append(" via ")
                                append(strategyName)
                            }
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (currentImport.applicationCount > 1) {
            Text(
                text = "Applied ${currentImport.applicationCount} times",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        CsvImportHistory(history)
    }
}

/** The file's application/unimport trail, newest first; only shown once the file has been unimported. */
@Composable
private fun CsvImportHistory(history: List<CsvImportHistoryEvent>) {
    // Without an unimport the "Imported"/"Applied N times" lines above already tell the whole story.
    if (history.none { it is CsvImportHistoryEvent.Unimported }) return
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = "Import history",
        style = MaterialTheme.typography.labelMedium,
    )
    // Bounded and scrollable so a long trail never pushes the rows table out of view.
    Column(
        modifier =
            Modifier
                .heightIn(max = HISTORY_MAX_HEIGHT)
                .verticalScroll(rememberScrollState()),
    ) {
        history.forEach { event ->
            Text(
                text =
                    when (event) {
                        is CsvImportHistoryEvent.Applied -> "Imported via ${event.strategyName} · ${event.at.displayDateTime()}"
                        is CsvImportHistoryEvent.Unimported -> "Unimported · ${event.at.displayDateTime()}"
                    },
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (event is CsvImportHistoryEvent.Unimported) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}

private val HISTORY_MAX_HEIGHT = 120.dp

/** Confirms and runs the delete, staying open to say why when it fails. */
@Composable
internal fun DeleteImportDialog(
    onDelete: suspend () -> Unit,
    onDeletingChange: (Boolean) -> Unit,
    onDeleted: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberSchemaAwareCoroutineScope()
    var isDeleting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun setDeleting(deleting: Boolean) {
        isDeleting = deleting
        onDeletingChange(deleting)
    }

    AlertDialog(
        onDismissRequest = { if (!isDeleting) onDismiss() },
        title = { Text("Delete Import?") },
        text = {
            Column {
                Text("Are you sure you want to delete this CSV import? This action cannot be undone.")
                errorMessage?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = it, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    setDeleting(true)
                    errorMessage = null
                    scope.launch {
                        try {
                            onDelete()
                            onDeleted()
                        } catch (expected: CancellationException) {
                            throw expected
                        } catch (expected: Exception) {
                            logger.e(expected) { "Delete failed: ${expected.message}" }
                            errorMessage = "Delete failed: ${expected.message}"
                            setDeleting(false)
                        }
                    }
                },
                enabled = !isDeleting,
            ) {
                Text(
                    text = "Delete",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDeleting) {
                Text("Cancel")
            }
        },
    )
}

/** Shown while there is no import: it is still loading, or it has gone. */
@Composable
internal fun MissingImport(isLoading: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (isLoading) {
            CircularProgressIndicator()
        } else {
            Text(
                text = "Import not found",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
