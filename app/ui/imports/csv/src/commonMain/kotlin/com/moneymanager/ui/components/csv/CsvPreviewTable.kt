package com.moneymanager.ui.components.csv

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.scrollbar.HorizontalScrollbarForScrollState
import com.moneymanager.compose.scrollbar.VerticalScrollbarForLazyList
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.ui.navigation.linuxHorizontalScrollWheel

internal val TRANSFER_COLUMN_WIDTH = 120.dp
internal val ROW_INDEX_COLUMN_WIDTH = 60.dp
internal val STATUS_COLUMN_WIDTH = 90.dp

// A menu lists this many values at once; typing narrows a longer column.
internal const val MAX_FILTER_VALUES = 200

internal enum class SortDirection { ASC, DESC }

internal sealed interface SortKey {
    data object Row : SortKey

    data object Status : SortKey

    data class CsvData(
        val columnIndex: Int,
    ) : SortKey
}

@Composable
fun CsvPreviewTable(
    columns: List<CsvColumn>,
    rows: List<CsvRow>,
    modifier: Modifier = Modifier,
    columnWidth: Dp = 150.dp,
    amountColumnIndex: Int? = null,
    failedRowIndexes: Set<Long> = emptySet(),
    scrollToRowIndex: Long? = null,
    initialColumnFilter: Map<String, Set<String>> = emptyMap(),
    // A DUPLICATE row's link: its own row index, the transfer it duplicates and whether its amount is positive.
    onDuplicateSourceClick: ((Long, TransferId, Boolean) -> Unit)? = null,
    onTransferClick: ((TransferId, Boolean) -> Unit)? = null,
    showImportColumns: Boolean = true,
) {
    val horizontalScrollState = rememberScrollState()
    val lazyListState = rememberLazyListState()

    val scrolledToRowIndex = remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(scrollToRowIndex, rows.size) {
        val targetRowIndex = scrollToRowIndex ?: return@LaunchedEffect
        if (scrolledToRowIndex.value == targetRowIndex) return@LaunchedEffect
        val targetIndex = rows.indexOfFirst { it.rowIndex == targetRowIndex }
        if (targetIndex >= 0) {
            lazyListState.animateScrollToItem(targetIndex)
            // It sits at the top now: move the list back by half of what is left of the screen, so the row is in the middle.
            val layout = lazyListState.layoutInfo
            layout.visibleItemsInfo.firstOrNull { it.index == targetIndex }?.let { row ->
                val viewport = layout.viewportEndOffset - layout.viewportStartOffset
                lazyListState.animateScrollBy(-(viewport - row.size).coerceAtLeast(0) / 2f)
            }
            scrolledToRowIndex.value = targetRowIndex
        }
    }

    var activeSortKey by remember { mutableStateOf<SortKey?>(null) }
    var sortDirection by remember { mutableStateOf(SortDirection.ASC) }

    val onHeaderClick: (SortKey) -> Unit =
        remember {
            { key ->
                when {
                    activeSortKey != key -> {
                        activeSortKey = key
                        sortDirection = SortDirection.ASC
                    }

                    sortDirection == SortDirection.ASC -> {
                        sortDirection = SortDirection.DESC
                    }

                    else -> {
                        activeSortKey = null
                    }
                }
            }
        }

    // A filter the caller opens the table with (by column name), started over only when it asks for another one.
    var filter by
        remember(initialColumnFilter, columns.isEmpty()) {
            mutableStateOf(CsvRowFilter.byColumnName(columns, initialColumnFilter))
        }
    val filteredRows = remember(rows, filter) { filter.apply(rows) }
    val distinctValues =
        remember(rows, columns) { columns.associate { it.columnIndex to distinctColumnValues(rows, it.columnIndex) } }
    val statuses = remember(rows) { rows.mapNotNull { it.importStatus }.distinct().sorted() }

    val sortedColumns = remember(columns) { columns.sortedBy { it.columnIndex } }

    val sortedRows =
        remember(filteredRows, activeSortKey, sortDirection) {
            val key = activeSortKey ?: return@remember filteredRows
            val comparator: Comparator<CsvRow> =
                when (key) {
                    SortKey.Row -> compareBy { it.rowIndex }
                    SortKey.Status -> compareBy { it.importStatus?.ordinal ?: -1 }
                    is SortKey.CsvData -> compareBy { it.values.getOrElse(key.columnIndex) { "" } }
                }
            if (sortDirection == SortDirection.ASC) {
                filteredRows.sortedWith(comparator)
            } else {
                filteredRows.sortedWith(comparator.reversed())
            }
        }

    Column(modifier = modifier.linuxHorizontalScrollWheel(horizontalScrollState)) {
        CsvTableFilterRow(
            filter = filter,
            onFilterChange = { filter = it },
            statuses = statuses,
            sortedColumns = sortedColumns,
            distinctValues = distinctValues,
            shownRowCount = filteredRows.size,
            rowCount = rows.size,
            columnWidth = columnWidth,
            showImportColumns = showImportColumns,
            horizontalScrollState = horizontalScrollState,
        )
        CsvTableHeaderRow(
            sortedColumns = sortedColumns,
            activeSortKey = activeSortKey,
            sortDirection = sortDirection,
            onHeaderClick = onHeaderClick,
            columnWidth = columnWidth,
            showImportColumns = showImportColumns,
            horizontalScrollState = horizontalScrollState,
        )

        // Data rows with vertical scrollbar
        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(state = lazyListState) {
                itemsIndexed(sortedRows) { _, row ->
                    CsvTableRow(
                        row = row,
                        columnCount = columns.size,
                        columnWidth = columnWidth,
                        amountColumnIndex = amountColumnIndex,
                        isFailed = row.rowIndex in failedRowIndexes,
                        isScrolledTo = row.rowIndex == scrollToRowIndex,
                        showImportColumns = showImportColumns,
                        horizontalScrollState = horizontalScrollState,
                        onDuplicateSourceClick = onDuplicateSourceClick,
                        onTransferClick = onTransferClick,
                    )
                }
            }

            VerticalScrollbarForLazyList(
                lazyListState = lazyListState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }

        // Horizontal scrollbar at the bottom
        HorizontalScrollbarForScrollState(
            scrollState = horizontalScrollState,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
