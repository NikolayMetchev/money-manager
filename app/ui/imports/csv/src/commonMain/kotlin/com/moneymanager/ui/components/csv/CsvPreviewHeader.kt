package com.moneymanager.ui.components.csv

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.ImportStatus
import com.moneymanager.ui.components.MultiSelectFilterDropdown

/** One value menu above each filterable column, and how many rows the choice leaves. */
@Composable
internal fun CsvTableFilterRow(
    filter: CsvRowFilter,
    onFilterChange: (CsvRowFilter) -> Unit,
    statuses: List<ImportStatus>,
    sortedColumns: List<CsvColumn>,
    distinctValues: Map<Int, List<String>>,
    shownRowCount: Int,
    rowCount: Int,
    columnWidth: Dp,
    showImportColumns: Boolean,
    horizontalScrollState: ScrollState,
) {
    // Filter row: one value menu above each filterable column
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(horizontalScrollState)) {
        Spacer(Modifier.width(ROW_INDEX_COLUMN_WIDTH))
        if (showImportColumns) {
            MultiSelectFilterDropdown(
                items = statuses,
                selectedKeys = filter.statuses,
                itemKey = { it },
                itemLabel = { it.label() },
                itemNoun = "status",
                itemNounPlural = "statuses",
                fieldLabel = "Status",
                onSelectionChange = { onFilterChange(filter.copy(statuses = it)) },
                modifier = Modifier.width(STATUS_COLUMN_WIDTH),
            )
            Spacer(Modifier.width(TRANSFER_COLUMN_WIDTH))
        }

        sortedColumns.forEach { column ->
            MultiSelectFilterDropdown(
                items = distinctValues[column.columnIndex].orEmpty(),
                selectedKeys = filter.columns[column.columnIndex].orEmpty(),
                itemKey = { it },
                itemLabel = { it.ifEmpty { "(blank)" } },
                searchText = { it },
                itemNoun = "value",
                fieldLabel = "Filter",
                maxVisibleItems = MAX_FILTER_VALUES,
                onSelectionChange = { onFilterChange(filter.withColumn(column.columnIndex, it)) },
                modifier = Modifier.width(columnWidth),
            )
        }
    }
    if (filter.isActive) {
        Text(
            text = "Showing $shownRowCount of $rowCount rows",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/** The column titles; a click on one sorts by it. */
@Composable
internal fun CsvTableHeaderRow(
    sortedColumns: List<CsvColumn>,
    activeSortKey: SortKey?,
    sortDirection: SortDirection,
    onHeaderClick: (SortKey) -> Unit,
    columnWidth: Dp,
    showImportColumns: Boolean,
    horizontalScrollState: ScrollState,
) {
    // Header row
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(horizontalScrollState)
                .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        // Row index column header
        SortableColumnHeader(
            text = "Row",
            sortKey = SortKey.Row,
            activeSortKey = activeSortKey,
            sortDirection = sortDirection,
            onHeaderClick = onHeaderClick,
            width = ROW_INDEX_COLUMN_WIDTH,
        )

        if (showImportColumns) {
            // Status column header
            SortableColumnHeader(
                text = "Status",
                sortKey = SortKey.Status,
                activeSortKey = activeSortKey,
                sortDirection = sortDirection,
                onHeaderClick = onHeaderClick,
                width = STATUS_COLUMN_WIDTH,
            )

            // Transaction navigation column header (not sortable)
            Box(
                modifier =
                    Modifier
                        .width(TRANSFER_COLUMN_WIDTH)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outline,
                        ).padding(8.dp),
            ) {
                SelectableText(
                    text = "Transaction",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // CSV columns
        sortedColumns.forEach { column ->
            SortableColumnHeader(
                text = column.originalName,
                sortKey = SortKey.CsvData(column.columnIndex),
                activeSortKey = activeSortKey,
                sortDirection = sortDirection,
                onHeaderClick = onHeaderClick,
                width = columnWidth,
            )
        }
    }
}

@Composable
private fun SortableColumnHeader(
    text: String,
    sortKey: SortKey,
    activeSortKey: SortKey?,
    sortDirection: SortDirection,
    onHeaderClick: (SortKey) -> Unit,
    width: Dp,
) {
    val isActive = activeSortKey == sortKey
    Box(
        modifier =
            Modifier
                .width(width)
                .clickable { onHeaderClick(sortKey) }
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline,
                ).padding(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SelectableText(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isActive) {
                Icon(
                    imageVector =
                        if (sortDirection == SortDirection.ASC) {
                            Icons.Filled.KeyboardArrowUp
                        } else {
                            Icons.Filled.KeyboardArrowDown
                        },
                    contentDescription =
                        if (sortDirection == SortDirection.ASC) "$text sorted ascending" else "$text sorted descending",
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
