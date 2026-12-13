package com.moneymanager.ui.screens.csv

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.Reimports
import com.moneymanager.csvimporter.supportsFile
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImportHistoryEvent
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
import com.moneymanager.ui.components.imports.ReimportDialog
import com.moneymanager.ui.components.imports.ReimportRepositories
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
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showApplyStrategyDialog by remember { mutableStateOf(false) }
    var showReimportDialog by remember { mutableStateOf(false) }
    var showUnimportDialog by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<CsvImportHistoryEvent>>(emptyList()) }
    var isDeleting by remember { mutableStateOf(false) }
    var deleteBlockedByHistory by remember(importId) { mutableStateOf<Boolean?>(null) }
    var importSuccessMessage by remember { mutableStateOf<String?>(null) }
    var importFailedRows by remember { mutableStateOf<List<String>>(emptyList()) }
    var failedRowIndexes by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var rowsRefreshTrigger by remember { mutableStateOf(0) }
    val [rows, isLoading] = rememberImportRows(importId, import, rowsRefreshTrigger, csvImportRepository)
    var sqliteError by remember(importId) { mutableStateOf<String?>(null) }
    val pdf = rememberPdfImportContent(importId, import, csvImportRepository)
    val sqlite = rememberSqliteImportContent(importId, import, scrollToRowIndex, csvImportRepository)
    var showManualEntry by remember(importId) { mutableStateOf(false) }

    // Observe strategies to re-check when new ones are added
    val strategies by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        csvImportStrategyRepository.getAllStrategies()
    }

    val hasMatchingStrategy =
        rememberHasMatchingStrategy(
            import = import,
            strategies = strategies,
            rows = rows,
            showApplyStrategyDialog = showApplyStrategyDialog,
            csvImportRepository = csvImportRepository,
            importEngine = importEngine,
            onSqliteError = { sqliteError = it },
        )
    val canApplyStrategy =
        import?.let { file ->
            if (importFileKind(file.originalFileName) == ImportFileKind.SQLITE) {
                strategies.any { it.supportsFile(file.originalFileName) }
            } else {
                rows.isNotEmpty() && hasMatchingStrategy
            }
        } == true

    // The import flow re-emits whenever its applications change (import, re-import, unimport).
    LaunchedEffect(import) {
        history = if (import == null) emptyList() else auditRepository.getCsvImportHistory(importId)
        deleteBlockedByHistory = import?.let { csvImportRepository.isImportNamedByHistory(importId) }
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(16.dp),
    ) {
        CsvImportActions(
            import = import,
            hasRows = rows.isNotEmpty(),
            isDeleting = isDeleting,
            canApplyStrategy = canApplyStrategy,
            canEnterManually = manualEntry != null && pdf.file != null,
            deleteBlockedByHistory = deleteBlockedByHistory,
            onBack = onBack,
            onManualEntry = { showManualEntry = true },
            onCreateStrategy = { onCreateStrategy(importId) },
            onApplyStrategy = { showApplyStrategyDialog = true },
            onReimport = { showReimportDialog = true },
            onUnimport = { showUnimportDialog = true },
            onDelete = { showDeleteDialog = true },
        )
        ImportResultMessages(importSuccessMessage, importFailedRows)

        Spacer(modifier = Modifier.height(8.dp))

        when (val currentImport = import) {
            null -> {
                MissingImport(isLoading)
            }

            else -> {
                CsvImportFileInfo(currentImport, history)

                Spacer(modifier = Modifier.height(16.dp))

                CsvImportContent(
                    currentImport = currentImport,
                    rows = rows,
                    isLoading = isLoading,
                    pdf = pdf,
                    sqlite = sqlite,
                    sqliteError = sqliteError,
                    failedRowIndexes = failedRowIndexes,
                    scrollToRowIndex = scrollToRowIndex,
                    columnFilter = columnFilter,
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

    if (showManualEntry && manualEntry != null) {
        manualEntry({ showManualEntry = false }, { showManualEntry = false })
    }

    if (showDeleteDialog) {
        DeleteImportDialog(
            onDelete = { importEngine.deleteCsvImport(importId) },
            onDeletingChange = { isDeleting = it },
            onDeleted = {
                showDeleteDialog = false
                onDeleted()
            },
            onDismiss = { showDeleteDialog = false },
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
