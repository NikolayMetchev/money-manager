package com.moneymanager.ui.audit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.ApiRequestId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.SourceRecord

@Composable
fun FieldValueRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    labelWidth: Dp = 100.dp,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(labelWidth),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
        )
    }
}

@Composable
fun FieldChangeRow(
    label: String,
    oldValue: String,
    newValue: String,
    suffix: String? = null,
    labelWidth: Dp = 100.dp,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(labelWidth),
        )
        Text(
            text = oldValue,
            style =
                MaterialTheme.typography.bodyMedium.copy(
                    textDecoration = TextDecoration.LineThrough,
                ),
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
        )
        Text(
            text = "\u2192",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = newValue,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (suffix != null) {
            Text(
                text = suffix,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun AuditSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun NoVisibleChangesText() {
    Text(
        text = "No visible changes recorded",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun DeletedFinalValuesLabel(errorColor: Color) {
    Text(
        text = "Deleted (final values):",
        style = MaterialTheme.typography.labelMedium,
        color = errorColor.copy(alpha = 0.8f),
    )
}

/**
 * Renders the provenance of one audit revision: where the row came from, which device recorded it,
 * and — for imports — deep links back to the originating staged row / API response.
 *
 * When [currentDeviceId] is supplied, sources recorded on that device are marked "(This Device)".
 */
@Composable
fun SourceInfoSection(
    source: SourceRecord?,
    labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    labelWidth: Dp = 100.dp,
    currentDeviceId: DeviceId? = null,
    onApiSourceClick: ((ApiSessionId, ApiRequestId, String) -> Unit)? = null,
    onCsvSourceClick: ((CsvImportId, Long) -> Unit)? = null,
) {
    Column(
        modifier = Modifier.padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "Source:",
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
        )

        if (source == null) {
            Text(
                text = "Source data missing",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            return@Column
        }

        val deviceSuffix = if (currentDeviceId != null && source.deviceId == currentDeviceId.id) " (This Device)" else ""
        when (val origin = source.source) {
            Source.Manual -> {
                PlatformOriginRows("Manual", deviceSuffix, source.deviceInfo, labelWidth)
            }

            Source.SampleGenerator -> {
                PlatformOriginRows("Sample Generator", deviceSuffix, source.deviceInfo, labelWidth)
            }

            is Source.File -> {
                val rowIndex = origin.rowIndex
                val fileName = source.fileName
                val kind = if (origin is Source.Sqlite) "SQLite database" else "CSV Import"
                FieldValueRow("Origin", "$kind$deviceSuffix", labelWidth = labelWidth)
                if (onCsvSourceClick != null) {
                    // The File link always opens the import; entities derived from the import as a
                    // whole (e.g. a pass-through conduit/merchant account, which has no single
                    // originating row) only show a Row link when the row is actually known — otherwise
                    // it would link to the non-existent "row 0".
                    CsvSourceLinkRow(
                        label = "File",
                        value = fileName ?: "Unknown file",
                        importId = origin.importId,
                        rowIndex = rowIndex ?: 0,
                        onCsvSourceClick = onCsvSourceClick,
                        labelWidth = labelWidth,
                    )
                    if (rowIndex != null) {
                        CsvSourceLinkRow(
                            label = "Row",
                            value = (origin as? Source.Sqlite)?.records?.joinToString { it.label }?.ifEmpty { null } ?: rowIndex.toString(),
                            importId = origin.importId,
                            rowIndex = rowIndex,
                            onCsvSourceClick = onCsvSourceClick,
                            labelWidth = labelWidth,
                        )
                    }
                } else if (fileName != null) {
                    FieldValueRow("File", fileName, labelWidth = labelWidth)
                }
                DeviceInfoRows(source.deviceInfo, labelWidth)
            }

            Source.System -> {
                FieldValueRow("Origin", "System", labelWidth = labelWidth)
            }

            is Source.Reconciliation -> {
                val copied = origin.copiedFrom
                FieldValueRow(
                    "Origin",
                    (
                        if (copied !=
                            null
                        ) {
                            "Reconciliation copy"
                        } else {
                            "Reconciliation"
                        }
                    ) + deviceSuffix,
                    labelWidth = labelWidth,
                )
                // The source's file row the copy is of (Koinly's, say), linked like an import's own.
                if (copied != null) {
                    val fileName = source.fileName ?: "Unknown file"
                    val rowIndex = copied.rowIndex
                    if (onCsvSourceClick != null) {
                        CsvSourceLinkRow("Copied from", fileName, copied.importId, rowIndex ?: 0, onCsvSourceClick, labelWidth)
                        if (rowIndex != null) {
                            CsvSourceLinkRow("Row", rowIndex.toString(), copied.importId, rowIndex, onCsvSourceClick, labelWidth)
                        }
                    } else {
                        FieldValueRow("Copied from", fileName, labelWidth = labelWidth)
                    }
                }
                DeviceInfoRows(source.deviceInfo, labelWidth)
            }

            Source.Reconciler -> {
                FieldValueRow("Origin", "Reconciler$deviceSuffix", labelWidth = labelWidth)
                DeviceInfoRows(source.deviceInfo, labelWidth)
            }

            Source.Merge, Source.Unmerge -> {
                val label = if (origin == Source.Merge) "Merge" else "Undo Merge"
                FieldValueRow("Origin", "$label$deviceSuffix", labelWidth = labelWidth)
                DeviceInfoRows(source.deviceInfo, labelWidth)
            }

            is Source.Api -> {
                val requestId = origin.requestId
                val jsonPath = origin.jsonPath
                if (requestId != null && jsonPath != null && onApiSourceClick != null) {
                    ApiSourceLinkRow(
                        sessionId = origin.sessionId,
                        requestId = requestId,
                        jsonPath = jsonPath.value,
                        originLabel = "API Import$deviceSuffix",
                        onApiSourceClick = onApiSourceClick,
                        labelWidth = labelWidth,
                    )
                } else {
                    FieldValueRow("Origin", "API Import$deviceSuffix", labelWidth = labelWidth)
                }
                DeviceInfoRows(source.deviceInfo, labelWidth)
            }
        }
    }
}

/**
 * "Origin" row for a source whose label names the platform it was recorded on (manual entry, sample
 * generation), followed by that device's details.
 */
@Composable
private fun PlatformOriginRows(
    label: String,
    deviceSuffix: String,
    deviceInfo: DeviceInfo?,
    labelWidth: Dp,
) {
    val platform =
        when (deviceInfo) {
            is DeviceInfo.Jvm -> " (Desktop)"
            is DeviceInfo.Native -> " (CLI)"
            is DeviceInfo.Web -> " (Browser)"
            is DeviceInfo.Android -> " (Android)"
            null -> ""
        }
    FieldValueRow("Origin", "$label$platform$deviceSuffix", labelWidth = labelWidth)
    DeviceInfoRows(deviceInfo, labelWidth)
}

@Composable
private fun DeviceInfoRows(
    deviceInfo: DeviceInfo?,
    labelWidth: Dp,
) {
    when (deviceInfo) {
        is DeviceInfo.Host -> {
            FieldValueRow("Machine", deviceInfo.machineName, labelWidth = labelWidth)
            FieldValueRow("OS", deviceInfo.osName, labelWidth = labelWidth)
        }

        is DeviceInfo.Android -> {
            FieldValueRow("Device", "${deviceInfo.deviceMake} ${deviceInfo.deviceModel}", labelWidth = labelWidth)
        }

        null -> {}
    }
}

@Composable
private fun CsvSourceLinkRow(
    label: String,
    value: String,
    importId: CsvImportId,
    rowIndex: Long,
    onCsvSourceClick: (CsvImportId, Long) -> Unit,
    labelWidth: Dp = 100.dp,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(labelWidth),
        )
        TextButton(
            onClick = { onCsvSourceClick(importId, rowIndex) },
            contentPadding = PaddingValues(0.dp),
        ) {
            Text(value)
        }
    }
}

@Composable
private fun ApiSourceLinkRow(
    sessionId: ApiSessionId,
    requestId: ApiRequestId,
    jsonPath: String,
    originLabel: String,
    onApiSourceClick: (ApiSessionId, ApiRequestId, String) -> Unit,
    labelWidth: Dp = 100.dp,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Origin:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(labelWidth),
        )
        TextButton(
            onClick = { onApiSourceClick(sessionId, requestId, jsonPath) },
            contentPadding = PaddingValues(0.dp),
        ) {
            Text(originLabel)
        }
    }
}
