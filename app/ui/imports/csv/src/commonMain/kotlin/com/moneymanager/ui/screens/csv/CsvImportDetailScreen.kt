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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.Reimports
import com.moneymanager.csvimporter.restageForStrategy
import com.moneymanager.csvimporter.selectForCsv
import com.moneymanager.csvimporter.selectForImport
import com.moneymanager.csvimporter.supportsFile
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.SqliteRowRef
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImportHistoryEvent
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.model.csv.SqliteImportFile
import com.moneymanager.domain.model.importFileKind
import com.moneymanager.domain.repository.AccountAttributeReadRepository
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AuditReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.ImportDirectoryReadRepository
import com.moneymanager.domain.repository.PassThroughAccountReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.deleteCsvImport
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.components.csv.CsvPreviewTable
import com.moneymanager.ui.components.csv.PdfLinesTable
import com.moneymanager.ui.components.imports.ReimportDialog
import com.moneymanager.ui.components.imports.ReimportRepositories
import com.moneymanager.ui.components.pdf.PdfViewer
import com.moneymanager.ui.util.displayDateTime
import kotlinx.coroutines.launch

@Composable
fun CsvImportDetailScreen(
    importId: CsvImportId,
    scrollToRowIndex: Long? = null,
    columnFilter: Map<String, Set<String>> = emptyMap(),
    csvImportRepository: CsvImportReadRepository,
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    accountMappingRepository: AccountMappingReadRepository,
    accountRepository: AccountReadRepository,
    accountAttributeRepository: AccountAttributeReadRepository,
    categoryRepository: CategoryReadRepository,
    currencyRepository: CurrencyReadRepository,
    personRepository: PersonReadRepository,
    passThroughAccountRepository: PassThroughAccountReadRepository,
    cryptoRepository: CryptoReadRepository,
    importDirectoryRepository: ImportDirectoryReadRepository,
    maintenance: Maintenance,
    transferSourceRepository: TransferSourceReadRepository,
    tradeRepository: TradeReadRepository,
    auditRepository: AuditReadRepository,
    importEngine: ImportEngine,
    reimports: Reimports,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
    onCreateStrategy: (CsvImportId) -> Unit = {},
    onCsvSourceClick: (CsvImportId, Long) -> Unit = { _, _ -> },
    onTransferClick: ((TransferId, Boolean) -> Unit)? = null,
    /** The manual entry of a PDF payslip or P60, shown over this screen; null where it isn't offered. */
    manualEntry: (@Composable (onDismiss: () -> Unit, onSaved: () -> Unit) -> Unit)? = null,
) {
    val scope = rememberSchemaAwareCoroutineScope()
    val import by rememberFlowAsStateWithSchemaErrorHandling(importId, initial = null) {
        csvImportRepository.getImport(importId)
    }
    var rows by remember { mutableStateOf<List<CsvRow>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showApplyStrategyDialog by remember { mutableStateOf(false) }
    var showReimportDialog by remember { mutableStateOf(false) }
    var showUnimportDialog by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<CsvImportHistoryEvent>>(emptyList()) }
    var isDeleting by remember { mutableStateOf(false) }
    var importSuccessMessage by remember { mutableStateOf<String?>(null) }
    var importFailedRows by remember { mutableStateOf<List<String>>(emptyList()) }
    var failedRowIndexes by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var rowsRefreshTrigger by remember { mutableStateOf(0) }
    var sqliteError by remember(importId) { mutableStateOf<String?>(null) }
    var hasMatchingStrategy by remember { mutableStateOf(false) }
    var pdfLines by remember { mutableStateOf<List<PdfTextLine>?>(null) }
    var sqliteFile by remember(importId) { mutableStateOf<SqliteImportFile?>(null) }
    var sqliteRefs by remember(importId, scrollToRowIndex) { mutableStateOf(emptyList<SqliteRowRef>()) }
    var showTables by remember(importId, scrollToRowIndex) { mutableStateOf(true) }
    LaunchedEffect(importId, import?.fileChecksum, scrollToRowIndex) {
        if (importFileKind(import?.originalFileName.orEmpty()) == ImportFileKind.SQLITE) {
            sqliteFile = csvImportRepository.getSqliteFile(importId)
            sqliteRefs = scrollToRowIndex?.let { csvImportRepository.getSqliteRefs(importId, it) }.orEmpty()
        }
    }
    var pdfView by remember { mutableStateOf(PdfView.ROWS) }
    // Empty for a payslip typed in by hand, which has no file to show.
    var pdfFile by remember(importId) { mutableStateOf<ByteArray?>(null) }
    var pdfTypedByHand by remember(importId) { mutableStateOf(false) }
    var showManualEntry by remember(importId) { mutableStateOf(false) }

    // Observe strategies to re-check when new ones are added
    val strategies by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        csvImportStrategyRepository.getAllStrategies()
    }

    val canApplyStrategy =
        import?.let { file ->
            if (importFileKind(file.originalFileName) == ImportFileKind.SQLITE) {
                strategies.any { it.supportsFile(file.originalFileName) }
            } else {
                rows.isNotEmpty() && hasMatchingStrategy
            }
        } == true

    // Check if there's a matching strategy for this import (filename/content-aware selection).
    // Re-runs when the import, the strategies list, or the loaded rows change.
    LaunchedEffect(import, strategies, rows, showApplyStrategyDialog) {
        import?.let { csvImport ->
            val matchingStrategy =
                if (importFileKind(csvImport.originalFileName) == ImportFileKind.SQLITE) {
                    if (showApplyStrategyDialog) return@LaunchedEffect
                    try {
                        sqliteError = null
                        strategies.selectForImport(csvImport, csvImportRepository)?.also {
                            restageForStrategy(csvImport, it, csvImportRepository, importEngine)
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: IllegalArgumentException) {
                        sqliteError = failure.message
                        null
                    }
                } else {
                    strategies.selectForCsv(csvImport.originalFileName, csvImport.columns, rows)
                }
            hasMatchingStrategy = matchingStrategy != null
        }
    }

    // The import flow re-emits whenever its applications change (import, re-import, unimport).
    LaunchedEffect(import) {
        history = if (import == null) emptyList() else auditRepository.getCsvImportHistory(importId)
    }

    // Restaging (after the strategy's line rules change) re-emits the import too.
    LaunchedEffect(import) {
        pdfLines = if (import == null) null else csvImportRepository.getPdfLines(importId)
        pdfFile = if (import == null) null else csvImportRepository.getPdfFile(importId)?.takeIf { it.isNotEmpty() }
        pdfTypedByHand = import != null && csvImportRepository.isPdfTypedByHand(importId)
    }

    // Determine amount column index by looking for common amount column names
    val amountColumnIndex =
        remember(import) {
            import
                ?.columns
                ?.indexOfFirst { column ->
                    val name = column.originalName.lowercase()
                    name == "amount" ||
                        name == "value" ||
                        name == "total" ||
                        name == "debit" ||
                        name == "credit" ||
                        name.contains("amount")
                }?.takeIf { it >= 0 }
        }

    // Load rows when import is available or after import completes
    LaunchedEffect(import, rowsRefreshTrigger) {
        scope
            .launch {
                val currentImport = import
                if (currentImport == null) {
                    rows = emptyList()
                    isLoading = false
                    return@launch
                }

                try {
                    isLoading = true
                    // Load all rows - the actual row count is stored in the import metadata
                    rows = csvImportRepository.getImportRows(importId, limit = currentImport.rowCount, offset = 0)
                } finally {
                    isLoading = false
                }
            }.join()
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(16.dp),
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
                if (manualEntry != null && pdfFile != null) {
                    TextButton(
                        onClick = { showManualEntry = true },
                        enabled = !isDeleting,
                        modifier = Modifier.testTag("manual-entry-button"),
                    ) {
                        Text(text = "Manual entry…", color = MaterialTheme.colorScheme.primary)
                    }
                }
                TextButton(
                    onClick = { onCreateStrategy(importId) },
                    enabled = !isDeleting && import != null,
                ) {
                    Text(
                        text = "Create Strategy",
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                TextButton(
                    onClick = { showApplyStrategyDialog = true },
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
                    onClick = { showReimportDialog = true },
                    enabled = !isDeleting && import?.lastAppliedStrategyId != null && rows.isNotEmpty(),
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
                    onClick = { showUnimportDialog = true },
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
                    onClick = { showDeleteDialog = true },
                    enabled = !isDeleting,
                ) {
                    Text(
                        text = "Delete",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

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

        Spacer(modifier = Modifier.height(8.dp))

        when (val currentImport = import) {
            null -> {
                if (isLoading) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Import not found",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            else -> {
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

                Spacer(modifier = Modifier.height(16.dp))

                // A PDF import keeps its text lines beside the rows its strategy assembled from them.
                val lines = pdfLines
                val file = pdfFile
                if (lines != null) {
                    if (pdfTypedByHand) {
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

                val snapshot = sqliteFile
                sqliteError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (snapshot != null) {
                    SecondaryTabRow(selectedTabIndex = if (showTables) 0 else 1) {
                        Tab(selected = showTables, onClick = { showTables = true }, text = { Text("Database tables") })
                        Tab(selected = !showTables, onClick = { showTables = false }, text = { Text("Strategy rows") })
                    }
                }
                // Data table
                if (snapshot != null && showTables) {
                    SqliteTables(snapshot.bytes, sqliteRefs)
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
                        onDuplicateSourceClick = { rowIndex, transferId, isPositiveAmount ->
                            scope.launch {
                                // Another file row that records the transaction: never this one, which a re-import may have left
                                // named as its creator. With none (an API import holds it), the transaction itself.
                                val csvSource =
                                    transferSourceRepository
                                        .getFileRowsRecording(transferId)
                                        .firstOrNull { it.importId != importId || it.rowIndex != rowIndex }
                                if (csvSource != null) {
                                    onCsvSourceClick(csvSource.importId, csvSource.rowIndex ?: 0)
                                } else {
                                    onTransferClick?.invoke(transferId, isPositiveAmount)
                                }
                            }
                        },
                        onTransferClick = onTransferClick,
                    )
                }
            }
        }
    }

    if (showManualEntry && manualEntry != null) {
        manualEntry({ showManualEntry = false }, { showManualEntry = false })
    }

    // Delete confirmation dialog
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Import?") },
            text = {
                Text("Are you sure you want to delete this CSV import? This action cannot be undone.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isDeleting = true
                        scope.launch {
                            importEngine.deleteCsvImport(importId)
                            showDeleteDialog = false
                            onDeleted()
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
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showUnimportDialog && import != null) {
        UnimportDialog(
            csvImport = checkNotNull(import),
            csvImportRepository = csvImportRepository,
            accountRepository = accountRepository,
            tradeRepository = tradeRepository,
            maintenance = maintenance,
            importEngine = importEngine,
            onDismiss = { showUnimportDialog = false },
            onComplete = { result ->
                showUnimportDialog = false
                importSuccessMessage = result.summary(checkNotNull(import).originalFileName)
                importFailedRows = emptyList()
                failedRowIndexes = emptySet()
                rowsRefreshTrigger++
            },
        )
    }

    // Apply Strategy dialog
    if (showApplyStrategyDialog && import != null) {
        ApplyStrategyDialog(
            csvImport = checkNotNull(import),
            rows = rows,
            csvImportRepository = csvImportRepository,
            tradeRepository = tradeRepository,
            csvImportStrategyRepository = csvImportStrategyRepository,
            accountMappingRepository = accountMappingRepository,
            accountRepository = accountRepository,
            accountAttributeRepository = accountAttributeRepository,
            categoryRepository = categoryRepository,
            currencyRepository = currencyRepository,
            personRepository = personRepository,
            passThroughAccountRepository = passThroughAccountRepository,
            cryptoRepository = cryptoRepository,
            maintenance = maintenance,
            importEngine = importEngine,
            onDismiss = { showApplyStrategyDialog = false },
            onImportComplete = { result ->
                showApplyStrategyDialog = false
                failedRowIndexes = result.failedRows.map { it.rowIndex }.toSet()
                importSuccessMessage = "Successfully imported ${result.successCount} transfers"
                importFailedRows =
                    result.failedRows.map { failed ->
                        "Row ${failed.rowIndex}: ${failed.errorMessage}"
                    }
                rowsRefreshTrigger++
            },
        )
    }

    // Re-import dialog: deletes what the file created and imports it again, so strategy and mapping
    // changes apply retroactively.
    if (showReimportDialog && import != null) {
        ReimportDialog(
            files = listOf(checkNotNull(import)),
            reimports = reimports,
            repositories =
                ReimportRepositories(
                    importDirectoryRepository,
                    accountRepository,
                    categoryRepository,
                    currencyRepository,
                    personRepository,
                ),
            onDismiss = { showReimportDialog = false },
            onComplete = {
                showReimportDialog = false
                rowsRefreshTrigger++
            },
        )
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

/** What a PDF import's detail shows: the rows its strategy assembled, the text lines they came from, or the file. */
private enum class PdfView(
    val label: String,
) {
    ROWS("Rows"),
    TEXT("Text"),
    FILE("PDF"),
}
