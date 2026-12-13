package com.moneymanager.ui.components.csv

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csv.ImportStatus

/** One data row, with its import status and error below when it has them. */
@Composable
internal fun CsvTableRow(
    row: CsvRow,
    columnCount: Int,
    columnWidth: Dp,
    amountColumnIndex: Int?,
    isFailed: Boolean,
    isScrolledTo: Boolean,
    showImportColumns: Boolean,
    horizontalScrollState: ScrollState,
    onDuplicateSourceClick: ((Long, TransferId, Boolean) -> Unit)?,
    onTransferClick: ((TransferId, Boolean) -> Unit)?,
) {
    val hasError = row.errorMessage != null
    val rowBackground =
        when {
            isFailed || hasError -> MaterialTheme.colorScheme.errorContainer
            isScrolledTo -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surface
        }

    Column {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(horizontalScrollState)
                    .background(rowBackground),
        ) {
            // Row index cell
            Box(
                modifier =
                    Modifier
                        .width(ROW_INDEX_COLUMN_WIDTH)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        ).padding(8.dp),
            ) {
                SelectableText(
                    text = row.rowIndex.toString(),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (isFailed) FontWeight.Bold else FontWeight.Normal,
                    color =
                        if (isFailed) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (showImportColumns) {
                // Status cell
                Box(
                    modifier =
                        Modifier
                            .width(STATUS_COLUMN_WIDTH)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            ).padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    row.importStatus?.let { status ->
                        val statusText = status.label()
                        val statusColor =
                            when (status) {
                                ImportStatus.IMPORTED -> MaterialTheme.colorScheme.primary
                                ImportStatus.DUPLICATE -> MaterialTheme.colorScheme.secondary
                                ImportStatus.UPDATED -> MaterialTheme.colorScheme.tertiary
                                ImportStatus.ERROR -> MaterialTheme.colorScheme.error
                                ImportStatus.SKIPPED -> MaterialTheme.colorScheme.outline
                            }
                        SelectableText(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColor,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                val isPositiveAmount =
                    isRowAmountPositive(
                        row = row,
                        amountColumnIndex = amountColumnIndex,
                    )

                // Transfer ID cell
                TransferIdCell(
                    importStatus = row.importStatus,
                    transferId = row.transferId,
                    isPositiveAmount = isPositiveAmount,
                    onDuplicateSourceClick =
                        onDuplicateSourceClick?.let { click ->
                            { id, positive -> click(row.rowIndex, id, positive) }
                        },
                    onClick = onTransferClick,
                )
            }

            // CSV data cells
            row.values.forEachIndexed { index, value ->
                if (index < columnCount) {
                    var expanded by remember(row.rowIndex, index) { mutableStateOf(false) }
                    Box(
                        modifier =
                            Modifier
                                .width(columnWidth)
                                .clickable { expanded = !expanded }
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                ).padding(8.dp),
                    ) {
                        SelectableText(
                            text = value,
                            style = MaterialTheme.typography.bodySmall,
                            color =
                                if (isFailed) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            maxLines = if (expanded) Int.MAX_VALUE else 1,
                            overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Error message row (shown below data row when there's an error)
        row.errorMessage?.let { error ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                SelectableText(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun TransferIdCell(
    importStatus: ImportStatus?,
    transferId: TransferId?,
    isPositiveAmount: Boolean,
    onDuplicateSourceClick: ((TransferId, Boolean) -> Unit)?,
    onClick: ((TransferId, Boolean) -> Unit)?,
) {
    val isDuplicate = importStatus == ImportStatus.DUPLICATE
    val clickAction =
        when {
            transferId == null -> {
                null
            }

            isDuplicate && onDuplicateSourceClick != null -> {
                (
                    {
                        onDuplicateSourceClick(transferId, isPositiveAmount)
                    }
                )
            }

            isDuplicate -> {
                null
            }

            onClick != null -> {
                ({ onClick(transferId, isPositiveAmount) })
            }

            else -> {
                null
            }
        }

    Box(
        modifier =
            Modifier
                .width(TRANSFER_COLUMN_WIDTH)
                .then(
                    if (clickAction != null) {
                        Modifier.clickable { clickAction() }
                    } else {
                        Modifier
                    },
                ).border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                ).padding(8.dp),
    ) {
        if (transferId != null) {
            Text(
                text = if (isDuplicate && onDuplicateSourceClick != null) "Source ->" else "View ->",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                textDecoration = if (clickAction != null) TextDecoration.Underline else TextDecoration.None,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun isRowAmountPositive(
    row: CsvRow,
    amountColumnIndex: Int?,
): Boolean =
    amountColumnIndex?.let { index ->
        val amount = row.values.getOrNull(index)?.trim()
        amount == null || (!amount.startsWith("-") && !amount.startsWith("("))
    } ?: true

@Composable
internal fun SelectableText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = TextStyle.Default,
    fontWeight: FontWeight? = null,
    textDecoration: TextDecoration? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    SelectionContainer {
        Text(
            text = text,
            modifier = modifier,
            color = color,
            style = style,
            fontWeight = fontWeight,
            textDecoration = textDecoration,
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}
