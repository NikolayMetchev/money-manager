package com.moneymanager.ui.screens

import androidx.compose.runtime.Composable
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.importdirectory.ImportDirectoryService
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.ui.screens.payslips.ManualEntryInitial
import com.moneymanager.ui.screens.payslips.PdfManualEntry
import com.moneymanager.ui.screens.payslips.PdfManualEntryRecorder
import kotlinx.coroutines.withContext

/**
 * Records [texts], typed by hand, against the PDF import [importId] (see [PdfManualEntryRecorder]) and imports the file
 * with whichever strategy matches its lines, off the UI thread: matching and refreshing the views take a while on a
 * large database. [own] is every transfer the file is expected to hold, when it is an edit of one imported document.
 */
@Suppress("LongParameterList")
internal suspend fun recordPdfManualEntry(
    importId: CsvImportId,
    texts: List<String>,
    own: Set<TransferId>?,
    supersedes: CsvImportId?,
    csvImportRepository: CsvImportReadRepository,
    accountRepository: AccountReadRepository,
    tradeRepository: TradeReadRepository,
    maintenance: Maintenance,
    importEngine: ImportEngine,
    importDirectoryService: ImportDirectoryService,
) = withContext(ioDispatcher) {
    PdfManualEntryRecorder(csvImportRepository, accountRepository, tradeRepository, maintenance, importEngine)
        .record(importId, texts, own, supersedes) { file ->
            importDirectoryService
                .applyCsvImportAll(importDirectoryService.planCsvImportAll(listOf(file)), sourceAccountOverride = null, onProgress = {})
                .filesImported == 1
        }
}

/**
 * The manual entry dialog for the PDF import [importId], recording through [recordPdfManualEntry]: the one place the
 * file screen and the Payslips and P60 tabs wire it, so each only says what to do once it is saved.
 */
@Composable
@Suppress("LongParameterList")
internal fun PdfManualEntryHost(
    importId: CsvImportId,
    own: Set<TransferId>?,
    supersedes: CsvImportId? = null,
    initial: ManualEntryInitial?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    csvImportRepository: CsvImportReadRepository,
    transactionRepository: TransactionReadRepository,
    accountRepository: AccountReadRepository,
    tradeRepository: TradeReadRepository,
    maintenance: Maintenance,
    importEngine: ImportEngine,
    importDirectoryService: ImportDirectoryService,
) {
    PdfManualEntry(
        importId = importId,
        csvImportRepository = csvImportRepository,
        transactionRepository = transactionRepository,
        initial = initial,
        onDismiss = onDismiss,
        onSaved = onSaved,
        record = { texts ->
            recordPdfManualEntry(
                importId,
                texts,
                own,
                supersedes,
                csvImportRepository,
                accountRepository,
                tradeRepository,
                maintenance,
                importEngine,
                importDirectoryService,
            )
        },
    )
}
