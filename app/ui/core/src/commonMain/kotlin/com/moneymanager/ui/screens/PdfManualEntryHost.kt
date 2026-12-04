package com.moneymanager.ui.screens

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.importdirectory.ImportDirectoryService
import com.moneymanager.importengineapi.ImportEngine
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
    csvImportRepository: CsvImportReadRepository,
    accountRepository: AccountReadRepository,
    tradeRepository: TradeReadRepository,
    maintenance: Maintenance,
    importEngine: ImportEngine,
    importDirectoryService: ImportDirectoryService,
) = withContext(ioDispatcher) {
    PdfManualEntryRecorder(csvImportRepository, accountRepository, tradeRepository, maintenance, importEngine)
        .record(importId, texts, own) { file ->
            importDirectoryService
                .applyCsvImportAll(importDirectoryService.planCsvImportAll(listOf(file)), sourceAccountOverride = null, onProgress = {})
                .filesImported == 1
        }
}
