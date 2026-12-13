package com.moneymanager.ui.screens.csv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.ui.components.csv.CsvPreviewTable
import com.moneymanager.ui.components.csv.PdfLinesTable
import com.moneymanager.ui.components.pdf.PdfViewer

/** The file's rows, or for a PDF or SQLite import the other things it holds, under tabs. */
@Composable
internal fun CsvImportContent(
    currentImport: CsvImport,
    rows: List<CsvRow>,
    isLoading: Boolean,
    pdf: PdfImportContent,
    sqlite: SqliteImportContent,
    sqliteError: String?,
    failedRowIndexes: Set<Long>,
    scrollToRowIndex: Long?,
    columnFilter: Map<String, Set<String>>,
    onDuplicateSourceClick: (Long, TransferId, Boolean) -> Unit,
    onTransferClick: ((TransferId, Boolean) -> Unit)?,
) {
    var pdfView by remember { mutableStateOf(PdfView.ROWS) }
    var showTables by remember(currentImport.id, scrollToRowIndex) { mutableStateOf(true) }
    // Determine amount column index by looking for common amount column names
    val amountColumnIndex =
        remember(currentImport) {
            currentImport.columns
                .indexOfFirst { column ->
                    val name = column.originalName.lowercase()
                    name == "amount" ||
                        name == "value" ||
                        name == "total" ||
                        name == "debit" ||
                        name == "credit" ||
                        name.contains("amount")
                }.takeIf { it >= 0 }
        }

    // A PDF import keeps its text lines beside the rows its strategy assembled from them.
    val lines = pdf.lines
    val file = pdf.file
    if (lines != null) {
        if (pdf.typedByHand) {
            Text(
                "Entered by hand: the lines below were typed, not read from the file.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("pdf-typed-by-hand"),
            )
        }
        val views = PdfView.entries.filter { it != PdfView.FILE || file != null }
        SecondaryTabRow(selectedTabIndex = views.indexOf(pdfView).coerceAtLeast(0)) {
            views.forEach { view ->
                Tab(selected = pdfView == view, onClick = { pdfView = view }, text = { Text(view.label) })
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }

    val snapshot = sqlite.file
    sqliteError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (snapshot != null) {
        SecondaryTabRow(selectedTabIndex = if (showTables) 0 else 1) {
            Tab(selected = showTables, onClick = { showTables = true }, text = { Text("Database tables") })
            Tab(selected = !showTables, onClick = { showTables = false }, text = { Text("Strategy rows") })
        }
    }
    // Data table
    if (snapshot != null && showTables) {
        SqliteTables(snapshot.bytes, sqlite.refs)
    } else if (lines != null && pdfView == PdfView.TEXT) {
        PdfLinesTable(lines = lines, modifier = Modifier.fillMaxSize())
    } else if (lines != null && pdfView == PdfView.FILE && file != null) {
        PdfViewer(bytes = file, modifier = Modifier.fillMaxSize())
    } else if (isLoading) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    } else if (rows.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No data rows",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        CsvPreviewTable(
            columns = currentImport.columns,
            rows = rows,
            modifier = Modifier.fillMaxSize(),
            amountColumnIndex = amountColumnIndex,
            failedRowIndexes = failedRowIndexes,
            scrollToRowIndex = scrollToRowIndex,
            initialColumnFilter = columnFilter,
            onDuplicateSourceClick = onDuplicateSourceClick,
            onTransferClick = onTransferClick,
        )
    }
}

/** What a PDF import's detail shows: the rows its strategy assembled, the text lines they came from, or the file. */
private enum class PdfView(
    val label: String,
) {
    ROWS("Rows"),
    TEXT("Text"),
    FILE("PDF"),
}
