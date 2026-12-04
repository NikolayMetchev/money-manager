package com.moneymanager.ui

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.moneymanager.apiimport.ApiImportService
import com.moneymanager.database.di.AppServices
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.importdirectory.ImportDirectoryService
import com.moneymanager.ui.navigation.ImportTab
import com.moneymanager.ui.navigation.NavigationHistory
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.screens.apistrategy.ApiConnectionsScreen
import com.moneymanager.ui.screens.apistrategy.ApiSessionTrafficScreen
import com.moneymanager.ui.screens.csv.CsvImportDetailScreen
import com.moneymanager.ui.screens.payslips.PdfManualEntry
import com.moneymanager.ui.screens.recordPdfManualEntry

/** Where imported records come from: a staged file's rows, the API connections and one API session's traffic. */
internal fun importSourceEntries(
    entries: EntryProviderScope<NavKey>,
    services: AppServices,
    importDirectoryService: ImportDirectoryService,
    apiImportService: ApiImportService,
    navigationHistory: NavigationHistory,
    onCsvSourceClick: (CsvImportId, Long) -> Unit,
    onTransferClick: (TransferId, Boolean) -> Unit,
    onTransactionsImported: () -> Unit,
    resetViewedIds: @Composable () -> Unit,
) {
    entries.entry<Screen.CsvImportDetail>(
        clazzContentKey = { "CsvImportDetail:${it.importId}" },
    ) { screen ->
        CsvImportDetailScreen(
            importId = screen.importId,
            scrollToRowIndex = screen.scrollToRowIndex,
            columnFilter = screen.columnFilter,
            csvImportRepository = services.imports.csvImportRepository,
            csvImportStrategyRepository = services.imports.csvImportStrategyRepository,
            accountMappingRepository = services.imports.accountMappingRepository,
            accountRepository = services.accounts.accountRepository,
            accountAttributeRepository = services.accounts.accountAttributeRepository,
            categoryRepository = services.accounts.categoryRepository,
            currencyRepository = services.accounts.currencyRepository,
            personRepository = services.people.personRepository,
            passThroughAccountRepository = services.imports.passThroughAccountRepository,
            cryptoRepository = services.accounts.cryptoRepository,
            importDirectoryRepository = services.imports.importDirectoryRepository,
            maintenance = services.imports.maintenance,
            transferSourceRepository = services.transactions.transferSourceRepository,
            tradeRepository = services.transactions.tradeRepository,
            auditRepository = services.audit.auditRepository,
            importEngine = services.transactions.importEngine,
            reimports = importDirectoryService.reimports,
            onBack = { navigationHistory.navigateBack() },
            onDeleted = { navigationHistory.navigateTo(Screen.Imports(ImportTab.FILES)) },
            onCreateStrategy = { importId ->
                navigationHistory.navigateTo(Screen.CsvStrategyEditor(importId))
            },
            onCsvSourceClick = onCsvSourceClick,
            onTransferClick = onTransferClick,
            manualEntry = { onDismiss, onSaved ->
                PdfManualEntry(
                    importId = screen.importId,
                    csvImportRepository = services.imports.csvImportRepository,
                    transactionRepository = services.transactions.transactionRepository,
                    onDismiss = onDismiss,
                    onSaved = {
                        onTransactionsImported()
                        onSaved()
                    },
                    record = { texts ->
                        recordPdfManualEntry(
                            importId = screen.importId,
                            texts = texts,
                            own = null,
                            csvImportRepository = services.imports.csvImportRepository,
                            accountRepository = services.accounts.accountRepository,
                            tradeRepository = services.transactions.tradeRepository,
                            maintenance = services.imports.maintenance,
                            importEngine = services.transactions.importEngine,
                            importDirectoryService = importDirectoryService,
                        )
                    },
                )
            },
        )
    }
    entries.entry<Screen.ConnectApi> {
        resetViewedIds()
        ApiConnectionsScreen(
            apiImportStrategyRepository = services.imports.apiImportStrategyRepository,
            apiSessionRepository = services.imports.apiSessionRepository,
            apiImportService = apiImportService,
            onBack = { navigationHistory.navigateBack() },
        )
    }

    entries.entry<Screen.ApiSessionTraffic>(
        clazzContentKey = { "ApiSessionTraffic:${it.sessionId}" },
    ) { screen ->
        resetViewedIds()
        ApiSessionTrafficScreen(
            apiSessionRepository = services.imports.apiSessionRepository,
            sessionId = screen.sessionId,
            highlightRequestId = screen.highlightRequestId,
            highlightJsonPath = screen.highlightJsonPath,
            onBack = { navigationHistory.navigateBack() },
        )
    }
}
