package com.moneymanager.ui

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.opened
import com.moneymanager.domain.model.timeline.TimelineSourceKind
import com.moneymanager.domain.strategy.StrategyKind
import com.moneymanager.ui.navigation.ImportTab
import com.moneymanager.ui.navigation.ReconciliationSubTab
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.screens.ImportsScreen
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

/** The Imports screen, every one of its tabs. */
internal fun importsEntries(
    entries: EntryProviderScope<NavKey>,
    app: AppNavigationContext,
) {
    val services = app.host.services
    entries.entry<Screen.Imports>(clazzContentKey = { "Imports" }) { screen ->
        app.resetViewedIds()
        ImportsScreen(
            selectedTab = screen.tab,
            onTabSelected = { tab ->
                app.onImportTab(tab)
                app.navigationHistory.replaceCurrentScreen(Screen.Imports(tab, screen.reconciliationSubTab))
            },
            onOpenTab = { tab ->
                app.onImportTab(tab)
                app.navigationHistory.navigateTo(Screen.Imports(tab))
            },
            reconciliationSubTab = screen.reconciliationSubTab,
            onReconciliationSubTabSelected = { subTab ->
                app.navigationHistory.replaceCurrentScreen(Screen.Imports(screen.tab, subTab))
            },
            // A step of its own, so Back returns to the Manual Entries it was made from.
            onOpenReconciliation = { focus ->
                app.importsViewState.reconciliationFocus.request = focus
                app.onImportTab(ImportTab.RECONCILIATION)
                app.navigationHistory.navigateTo(
                    Screen.Imports(ImportTab.RECONCILIATION, ReconciliationSubTab.EXTERNAL),
                )
            },
            reconciliationFocus = app.importsViewState.reconciliationFocus,
            importDirectoryRepository = services.imports.importDirectoryRepository,
            importTimelineRepository = services.imports.importTimelineRepository,
            reconciliationRepository = services.imports.reconciliationRepository,
            importDirectoryService = app.sessionImports.directories,
            apiImportService = app.sessionImports.apis,
            driveFolderBrowser = app.host.driveFolderBrowser,
            csvImportRepository = services.imports.csvImportRepository,
            csvImportStrategyRepository = services.imports.csvImportStrategyRepository,
            accountMappingRepository = services.imports.accountMappingRepository,
            accountMappingExportService = services.imports.accountMappingExportService,
            onAccountMappingSaved = app.reimportOffers.onAccountMappingSaved,
            appVersion = app.host.appVersion,
            passThroughAccountRepository = services.imports.passThroughAccountRepository,
            categoryRepository = services.accounts.categoryRepository,
            apiSessionRepository = services.imports.apiSessionRepository,
            apiImportStrategyRepository = services.imports.apiImportStrategyRepository,
            accountAttributeRepository = services.accounts.accountAttributeRepository,
            accountRepository = services.accounts.accountRepository,
            currencyRepository = services.accounts.currencyRepository,
            cryptoRepository = services.accounts.cryptoRepository,
            importRecordRepository = services.imports.importRecordRepository,
            transactionRepository = services.transactions.transactionRepository,
            tradeRepository = services.transactions.tradeRepository,
            transferSourceRepository = services.transactions.transferSourceRepository,
            maintenance = services.imports.maintenance,
            personRepository = services.people.personRepository,
            personAccountOwnershipRepository = services.people.personAccountOwnershipRepository,
            importEngine = services.transactions.importEngine,
            deviceId = services.deviceId,
            onCsvImportClick = { importId ->
                app.navigationHistory.navigateTo(Screen.CsvImportDetail(importId))
            },
            onCsvImportRowsClick = { importId, columnFilter ->
                app.navigationHistory.navigateTo(
                    Screen.CsvImportDetail(importId, columnFilter = columnFilter),
                )
            },
            onReconciliationLegClick = { leg ->
                app.navigationHistory.navigateTo(
                    Screen.AccountTransactions(
                        accountId = leg.accountId,
                        accountName =
                            app.accounts().find { it.id == leg.accountId }?.name ?: leg.accountId.toString(),
                        scrollToTransferId = TransferId(leg.transactionId),
                    ),
                )
            },
            matchPickerState = app.importsViewState.matchPicker,
            reconciliationCache = app.importsViewState.reconciliationCache,
            manualEntrySuggestionCache = app.importsViewState.manualEntrySuggestionCache,
            onReconciliationSourceClick = { leg ->
                app.scope.launch {
                    val sources =
                        when (val id = leg.transactionRef) {
                            is TradeId -> {
                                services.audit.auditRepository
                                    .getAuditHistoryForTrade(id)
                                    .mapNotNull { it.source }
                            }

                            is TransferId -> {
                                services.transactions.transferSourceRepository
                                    .getSourcesForTransaction(id)
                            }

                            else -> {
                                emptyList()
                            }
                        }.sortedBy { it.revisionId }.map { it.source.opened }
                    (
                        sources.firstOrNull { it is Source.File }
                            ?: sources.firstOrNull { it is Source.Api }
                    )?.let(app.onSourceClick)
                }
            },
            onSourceClick = app.onSourceClick,
            balanceCheckCache = app.importsViewState.balanceCheckCache,
            onOpenTransfer = { accountId, transferId ->
                app.navigationHistory.navigateTo(
                    Screen.AccountTransactions(
                        accountId = accountId,
                        accountName =
                            app
                                .accounts()
                                .find {
                                    it.id == accountId
                                }?.name ?: accountId.toString(),
                        scrollToTransferId = transferId,
                    ),
                )
            },
            onOpenTransferSource = { transferId ->
                app.scope.launch {
                    services.transactions.transferSourceRepository
                        .getSourcesForTransaction(transferId)
                        .sortedBy { it.revisionId }
                        .map { it.source.opened }
                        .firstOrNull { it is Source.File }
                        ?.let(app.onSourceClick)
                }
            },
            reportedBalanceRepository = services.imports.reportedBalanceRepository,
            // Folders need an import file source, which the browser doesn't have yet.
            showImportDirectories = app.host.importFileSourceFactory != null,
            onTimelineFileClick = { file ->
                when (file.kind) {
                    TimelineSourceKind.CSV -> {
                        app.navigationHistory.navigateTo(
                            Screen.CsvImportDetail(CsvImportId(Uuid.parse(file.fileId))),
                        )
                    }

                    TimelineSourceKind.API -> {
                        app.navigationHistory.navigateTo(
                            Screen.ApiSessionTraffic(ApiSessionId(file.fileId.toLong())),
                        )
                    }

                    TimelineSourceKind.MANUAL -> {}
                }
            },
            onCsvStrategiesClick = {
                app.navigationHistory.navigateTo(Screen.CsvStrategies)
            },
            onAddCredentialClick = {
                app.navigationHistory.navigateTo(Screen.ConnectApi)
            },
            onApiStrategiesClick = {
                app.navigationHistory.navigateTo(Screen.ApiStrategies)
            },
            onSessionClick = { session ->
                app.navigationHistory.navigateTo(Screen.ApiSessionTraffic(session.id))
            },
            onImportDirectoryAuditClick = { directory ->
                app.navigationHistory.navigateTo(
                    Screen.ImportDirectoryAuditHistory(directory.id, directory.name),
                )
            },
            onTransactionsImported = {
                app.viewState.transactionRefreshTrigger++
            },
            onBrowsePassThroughCatalog = {
                app.navigationHistory.navigateTo(Screen.StrategyCatalog(StrategyKind.PASS_THROUGH))
            },
        )
    }
}
