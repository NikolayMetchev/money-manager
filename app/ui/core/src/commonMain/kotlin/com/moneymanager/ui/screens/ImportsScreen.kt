package com.moneymanager.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.moneymanager.apiimport.ApiImportService
import com.moneymanager.builtin.UkP60Strategies.ManualP60
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.csvimporter.BulkReimportResult
import com.moneymanager.csvimporter.executeCsvUnimport
import com.moneymanager.csvimporter.planCsvUnimport
import com.moneymanager.database.service.AccountMappingExportService
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.ApiSession
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.importdirectory.ImportDirectory
import com.moneymanager.domain.model.reconciliation.ReconciliationFocus
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.timeline.ImportFileDateRange
import com.moneymanager.domain.repository.AccountAttributeReadRepository
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.ApiImportStrategyReadRepository
import com.moneymanager.domain.repository.ApiSessionReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.ImportDirectoryReadRepository
import com.moneymanager.domain.repository.ImportRecordReadRepository
import com.moneymanager.domain.repository.ImportTimelineReadRepository
import com.moneymanager.domain.repository.PassThroughAccountReadRepository
import com.moneymanager.domain.repository.PersonAccountOwnershipReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.ReconciliationReadRepository
import com.moneymanager.domain.repository.ReportedBalanceReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importdirectory.ImportDirectoryService
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.deleteCsvImport
import com.moneymanager.importengineapi.setCsvImportIgnored
import com.moneymanager.importfilesource.DriveFolderBrowser
import com.moneymanager.ui.components.imports.resolveImportDirectories
import com.moneymanager.ui.components.imports.stagedImportPath
import com.moneymanager.ui.foundation.LocalUiStateStore
import com.moneymanager.ui.foundation.ReconciliationFocusState
import com.moneymanager.ui.foundation.rememberPersistedState
import com.moneymanager.ui.navigation.ImportTab
import com.moneymanager.ui.navigation.ReconciliationSubTab
import com.moneymanager.ui.screens.accountmapping.AccountMappingsScreen
import com.moneymanager.ui.screens.accountmapping.OnAccountMappingSaved
import com.moneymanager.ui.screens.apistrategy.ApiSessionsScreen
import com.moneymanager.ui.screens.csv.ImportFilesScreen
import com.moneymanager.ui.screens.importdirectory.ImportDirectoriesSection
import com.moneymanager.ui.screens.payslips.P60Editor
import com.moneymanager.ui.screens.payslips.P60Screen
import com.moneymanager.ui.screens.payslips.PayslipEditor
import com.moneymanager.ui.screens.payslips.PayslipsScreen
import com.moneymanager.ui.screens.payslips.findPdfEditTarget
import com.moneymanager.ui.screens.payslips.isDescribedBy
import com.moneymanager.ui.screens.payslips.selectPayslip
import com.moneymanager.ui.screens.payslips.stageManualP60
import com.moneymanager.ui.screens.payslips.stageManualPayslip
import com.moneymanager.ui.screens.reconciliation.BalanceCheckCache
import com.moneymanager.ui.screens.reconciliation.BalanceReconciliationScreen
import com.moneymanager.ui.screens.reconciliation.CardLast4Screen
import com.moneymanager.ui.screens.reconciliation.MatchPickerState
import com.moneymanager.ui.screens.reconciliation.ReconciliationCache
import com.moneymanager.ui.screens.reconciliation.ReconciliationScreen
import com.moneymanager.ui.screens.timeline.ImportTimelineScreen
import com.moneymanager.ui.screens.transactions.ManualEntriesScreen
import com.moneymanager.ui.screens.transactions.ManualEntrySuggestionCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer

@Composable
fun ImportsScreen(
    selectedTab: ImportTab,
    onTabSelected: (ImportTab) -> Unit,
    // A step of its own: Back returns to the tab it was opened from.
    onOpenTab: (ImportTab) -> Unit = onTabSelected,
    reconciliationSubTab: ReconciliationSubTab,
    onReconciliationSubTabSelected: (ReconciliationSubTab) -> Unit,
    onOpenReconciliation: (ReconciliationFocus) -> Unit,
    importDirectoryRepository: ImportDirectoryReadRepository,
    importTimelineRepository: ImportTimelineReadRepository,
    reconciliationRepository: ReconciliationReadRepository,
    reportedBalanceRepository: ReportedBalanceReadRepository,
    importDirectoryService: ImportDirectoryService,
    apiImportService: ApiImportService,
    driveFolderBrowser: DriveFolderBrowser?,
    csvImportRepository: CsvImportReadRepository,
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    accountMappingRepository: AccountMappingReadRepository,
    accountMappingExportService: AccountMappingExportService,
    appVersion: AppVersion,
    passThroughAccountRepository: PassThroughAccountReadRepository,
    categoryRepository: CategoryReadRepository,
    apiSessionRepository: ApiSessionReadRepository,
    apiImportStrategyRepository: ApiImportStrategyReadRepository,
    accountAttributeRepository: AccountAttributeReadRepository,
    accountRepository: AccountReadRepository,
    currencyRepository: CurrencyReadRepository,
    cryptoRepository: CryptoReadRepository,
    importRecordRepository: ImportRecordReadRepository,
    transactionRepository: TransactionReadRepository,
    tradeRepository: TradeReadRepository,
    transferSourceRepository: TransferSourceReadRepository,
    maintenance: Maintenance,
    personRepository: PersonReadRepository,
    personAccountOwnershipRepository: PersonAccountOwnershipReadRepository,
    importEngine: ImportEngine,
    deviceId: DeviceId,
    onCsvImportClick: (CsvImportId) -> Unit,
    // Opens a file with its table filtered (column name to the values kept).
    onCsvImportRowsClick: (CsvImportId, Map<String, Set<String>>) -> Unit = { id, _ -> onCsvImportClick(id) },
    onTimelineFileClick: (ImportFileDateRange) -> Unit,
    onCsvStrategiesClick: () -> Unit,
    onAddCredentialClick: () -> Unit,
    onApiStrategiesClick: () -> Unit,
    onSessionClick: (ApiSession) -> Unit,
    onImportDirectoryAuditClick: (ImportDirectory) -> Unit,
    onTransactionsImported: () -> Unit,
    onBrowsePassThroughCatalog: () -> Unit = {},
    onAccountMappingSaved: OnAccountMappingSaved = { _, _, _ -> },
    onReconciliationLegClick: (ReconciliationLeg) -> Unit = {},
    onReconciliationSourceClick: (ReconciliationLeg) -> Unit = {},
    onSourceClick: (Source) -> Unit = {},
    // Opens a transfer in an account's transactions, and the file a transfer was imported from.
    onOpenTransfer: (AccountId, TransferId) -> Unit = { _, _ -> },
    onOpenTransferSource: (TransferId) -> Unit = {},
    matchPickerState: MatchPickerState = remember { MatchPickerState() },
    reconciliationCache: ReconciliationCache = remember { ReconciliationCache() },
    manualEntrySuggestionCache: ManualEntrySuggestionCache = remember { ManualEntrySuggestionCache() },
    balanceCheckCache: BalanceCheckCache = remember { BalanceCheckCache() },
    reconciliationFocus: ReconciliationFocusState,
    showImportDirectories: Boolean = true,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = selectedTab.ordinal) {
            ImportTab.entries.forEach { tab ->
                Tab(
                    selected = selectedTab == tab,
                    onClick = { onTabSelected(tab) },
                    text = { Text(tab.label) },
                )
            }
        }

        when (selectedTab) {
            ImportTab.FILES -> {
                FilesTab(
                    importDirectoryRepository = importDirectoryRepository,
                    importTimelineRepository = importTimelineRepository,
                    importDirectoryService = importDirectoryService,
                    driveFolderBrowser = driveFolderBrowser,
                    csvImportRepository = csvImportRepository,
                    csvImportStrategyRepository = csvImportStrategyRepository,
                    categoryRepository = categoryRepository,
                    accountRepository = accountRepository,
                    currencyRepository = currencyRepository,
                    tradeRepository = tradeRepository,
                    maintenance = maintenance,
                    personRepository = personRepository,
                    importEngine = importEngine,
                    deviceId = deviceId,
                    onCsvImportClick = onCsvImportClick,
                    onCsvStrategiesClick = onCsvStrategiesClick,
                    onImportDirectoryAuditClick = onImportDirectoryAuditClick,
                    showImportDirectories = showImportDirectories,
                )
            }

            ImportTab.API -> {
                ApiSessionsScreen(
                    apiSessionRepository = apiSessionRepository,
                    importTimelineRepository = importTimelineRepository,
                    apiImportStrategyRepository = apiImportStrategyRepository,
                    accountAttributeRepository = accountAttributeRepository,
                    accountRepository = accountRepository,
                    currencyRepository = currencyRepository,
                    cryptoRepository = cryptoRepository,
                    importRecordRepository = importRecordRepository,
                    accountMappingRepository = accountMappingRepository,
                    maintenance = maintenance,
                    deviceId = deviceId,
                    apiImportService = apiImportService,
                    reimports = importDirectoryService.reimports,
                    onAddCredentialClick = onAddCredentialClick,
                    onApiStrategiesClick = onApiStrategiesClick,
                    onSessionClick = onSessionClick,
                    onTransactionsImported = onTransactionsImported,
                )
            }

            ImportTab.MISC -> {
                MiscImportsTab(
                    passThroughAccountRepository = passThroughAccountRepository,
                    accountMappingRepository = accountMappingRepository,
                    accountRepository = accountRepository,
                    categoryRepository = categoryRepository,
                    personRepository = personRepository,
                    accountMappingExportService = accountMappingExportService,
                    appVersion = appVersion,
                    importEngine = importEngine,
                    onAccountMappingSaved = onAccountMappingSaved,
                    onBrowsePassThroughCatalog = onBrowsePassThroughCatalog,
                )
            }

            ImportTab.TIMELINE -> {
                ImportTimelineScreen(
                    importTimelineRepository = importTimelineRepository,
                    accountRepository = accountRepository,
                    personRepository = personRepository,
                    personAccountOwnershipRepository = personAccountOwnershipRepository,
                    onOpenFile = onTimelineFileClick,
                )
            }

            ImportTab.RECONCILIATION -> {
                ReconciliationTab(
                    reconciliationSubTab = reconciliationSubTab,
                    onReconciliationSubTabSelected = onReconciliationSubTabSelected,
                    onOpenReconciliation = onOpenReconciliation,
                    importDirectoryRepository = importDirectoryRepository,
                    reconciliationRepository = reconciliationRepository,
                    reportedBalanceRepository = reportedBalanceRepository,
                    importDirectoryService = importDirectoryService,
                    csvImportRepository = csvImportRepository,
                    csvImportStrategyRepository = csvImportStrategyRepository,
                    categoryRepository = categoryRepository,
                    accountAttributeRepository = accountAttributeRepository,
                    accountRepository = accountRepository,
                    currencyRepository = currencyRepository,
                    transactionRepository = transactionRepository,
                    tradeRepository = tradeRepository,
                    maintenance = maintenance,
                    personRepository = personRepository,
                    onCsvImportRowsClick = onCsvImportRowsClick,
                    onTransactionsImported = onTransactionsImported,
                    onReconciliationLegClick = onReconciliationLegClick,
                    onReconciliationSourceClick = onReconciliationSourceClick,
                    onSourceClick = onSourceClick,
                    matchPickerState = matchPickerState,
                    reconciliationCache = reconciliationCache,
                    manualEntrySuggestionCache = manualEntrySuggestionCache,
                    balanceCheckCache = balanceCheckCache,
                    reconciliationFocus = reconciliationFocus,
                )
            }

            ImportTab.PAYSLIPS -> {
                PayslipsTab(
                    importDirectoryService = importDirectoryService,
                    csvImportRepository = csvImportRepository,
                    accountRepository = accountRepository,
                    transactionRepository = transactionRepository,
                    tradeRepository = tradeRepository,
                    transferSourceRepository = transferSourceRepository,
                    maintenance = maintenance,
                    importEngine = importEngine,
                    onTransactionsImported = onTransactionsImported,
                    onOpenTransfer = onOpenTransfer,
                    onOpenTransferSource = onOpenTransferSource,
                )
            }

            ImportTab.P60 -> {
                P60Tab(
                    onOpenTab = onOpenTab,
                    importDirectoryService = importDirectoryService,
                    csvImportRepository = csvImportRepository,
                    accountRepository = accountRepository,
                    transactionRepository = transactionRepository,
                    tradeRepository = tradeRepository,
                    transferSourceRepository = transferSourceRepository,
                    maintenance = maintenance,
                    importEngine = importEngine,
                    onTransactionsImported = onTransactionsImported,
                    onOpenTransferSource = onOpenTransferSource,
                )
            }
        }
    }
}

@Composable
private fun FilesTab(
    importDirectoryRepository: ImportDirectoryReadRepository,
    importTimelineRepository: ImportTimelineReadRepository,
    importDirectoryService: ImportDirectoryService,
    driveFolderBrowser: DriveFolderBrowser?,
    csvImportRepository: CsvImportReadRepository,
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    categoryRepository: CategoryReadRepository,
    accountRepository: AccountReadRepository,
    currencyRepository: CurrencyReadRepository,
    tradeRepository: TradeReadRepository,
    maintenance: Maintenance,
    personRepository: PersonReadRepository,
    importEngine: ImportEngine,
    deviceId: DeviceId,
    onCsvImportClick: (CsvImportId) -> Unit,
    onCsvStrategiesClick: () -> Unit,
    onImportDirectoryAuditClick: (ImportDirectory) -> Unit,
    showImportDirectories: Boolean,
) {
    ImportFilesScreen(
        importDirectoryService = importDirectoryService,
        csvImportRepository = csvImportRepository,
        importTimelineRepository = importTimelineRepository,
        importDirectoryRepository = importDirectoryRepository,
        csvImportStrategyRepository = csvImportStrategyRepository,
        accountRepository = accountRepository,
        categoryRepository = categoryRepository,
        currencyRepository = currencyRepository,
        personRepository = personRepository,
        tradeRepository = tradeRepository,
        maintenance = maintenance,
        importEngine = importEngine,
        onImportClick = onCsvImportClick,
        onStrategiesClick = onCsvStrategiesClick,
        directories =
            if (showImportDirectories) {
                { onShowFiles, onRunStarted ->
                    ImportDirectoriesSection(
                        importDirectoryService = importDirectoryService,
                        importDirectoryRepository = importDirectoryRepository,
                        csvImportRepository = csvImportRepository,
                        accountRepository = accountRepository,
                        categoryRepository = categoryRepository,
                        personRepository = personRepository,
                        deviceId = deviceId,
                        driveFolderBrowser = driveFolderBrowser,
                        onShowFiles = onShowFiles,
                        onOpenAudit = onImportDirectoryAuditClick,
                        unimportCsv = { id ->
                            executeCsvUnimport(
                                plan = planCsvUnimport(id, csvImportRepository),
                                accountRepository = accountRepository,
                                tradeRepository = tradeRepository,
                                maintenance = maintenance,
                                importEngine = importEngine,
                            )
                            // Unimport parks the file on the Ignored tab; re-downloading it is meant to
                            // import it again.
                            importEngine.setCsvImportIgnored(id, ignored = false)
                        },
                        onRunStarted = onRunStarted,
                        // The Files tab offers "Download all" in the panel's header.
                        showDownloadAll = false,
                    )
                }
            } else {
                null
            },
    )
}

@Composable
private fun ReconciliationTab(
    reconciliationSubTab: ReconciliationSubTab,
    onReconciliationSubTabSelected: (ReconciliationSubTab) -> Unit,
    onOpenReconciliation: (ReconciliationFocus) -> Unit,
    importDirectoryRepository: ImportDirectoryReadRepository,
    reconciliationRepository: ReconciliationReadRepository,
    reportedBalanceRepository: ReportedBalanceReadRepository,
    importDirectoryService: ImportDirectoryService,
    csvImportRepository: CsvImportReadRepository,
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    categoryRepository: CategoryReadRepository,
    accountAttributeRepository: AccountAttributeReadRepository,
    accountRepository: AccountReadRepository,
    currencyRepository: CurrencyReadRepository,
    transactionRepository: TransactionReadRepository,
    tradeRepository: TradeReadRepository,
    maintenance: Maintenance,
    personRepository: PersonReadRepository,
    onCsvImportRowsClick: (CsvImportId, Map<String, Set<String>>) -> Unit,
    onTransactionsImported: () -> Unit,
    onReconciliationLegClick: (ReconciliationLeg) -> Unit,
    onReconciliationSourceClick: (ReconciliationLeg) -> Unit,
    onSourceClick: (Source) -> Unit,
    matchPickerState: MatchPickerState,
    reconciliationCache: ReconciliationCache,
    manualEntrySuggestionCache: ManualEntrySuggestionCache,
    balanceCheckCache: BalanceCheckCache,
    reconciliationFocus: ReconciliationFocusState,
) {
    ReconciliationImportsTab(
        subTab = reconciliationSubTab,
        onSubTabSelected = onReconciliationSubTabSelected,
        reconciliation = {
            ReconciliationScreen(
                reconciliationRepository = reconciliationRepository,
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
                transactionRepository = transactionRepository,
                onOpenLeg = onReconciliationLegClick,
                onOpenSource = onReconciliationSourceClick,
                refreshViews = { maintenance.refreshMaterializedViews() },
                pickerState = matchPickerState,
                cache = reconciliationCache,
                focus = reconciliationFocus,
            )
        },
        manualEntries = {
            ManualEntriesScreen(
                csvImportStrategyRepository = csvImportStrategyRepository,
                transactionRepository = transactionRepository,
                tradeRepository = tradeRepository,
                currencyRepository = currencyRepository,
                reconciliationRepository = reconciliationRepository,
                accountRepository = accountRepository,
                suggestionCache = manualEntrySuggestionCache,
                onOpenSource = onReconciliationSourceClick,
                onOpenReconciliation = onOpenReconciliation,
                maintenance = maintenance,
                onTransactionsImported = onTransactionsImported,
            )
        },
        cards = {
            CardLast4Screen(
                csvImportRepository = csvImportRepository,
                importDirectoryRepository = importDirectoryRepository,
                onOpenFile = onCsvImportRowsClick,
                csvImportStrategyRepository = csvImportStrategyRepository,
                accountAttributeRepository = accountAttributeRepository,
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
                prepareReimport = { ids, onProgress ->
                    val reimports = importDirectoryService.reimports
                    val files =
                        ids.mapNotNull { id -> csvImportRepository.getImport(id).first() }
                    val directories =
                        resolveImportDirectories(
                            importDirectoryRepository.csvImportDirectories().first(),
                            importDirectoryRepository.getAllDirectories().first(),
                        )
                    val reimport = reimports.prepareAll(files, onProgress) { stagedImportPath(it, directories) }
                    val run: suspend () -> BulkReimportResult = {
                        reimport().also { if (it.transfersCreated > 0) onTransactionsImported() }
                    }
                    run
                },
            )
        },
        balances = {
            BalanceReconciliationScreen(
                reportedBalanceRepository = reportedBalanceRepository,
                reconciliationRepository = reconciliationRepository,
                onOpenLeg = onReconciliationLegClick,
                onOpenSource = onSourceClick,
                cache = balanceCheckCache,
            )
        },
    )
}

@Composable
private fun PayslipsTab(
    importDirectoryService: ImportDirectoryService,
    csvImportRepository: CsvImportReadRepository,
    accountRepository: AccountReadRepository,
    transactionRepository: TransactionReadRepository,
    tradeRepository: TradeReadRepository,
    transferSourceRepository: TransferSourceReadRepository,
    maintenance: Maintenance,
    importEngine: ImportEngine,
    onTransactionsImported: () -> Unit,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenTransferSource: (TransferId) -> Unit,
) {
    PayslipsScreen(
        transactionRepository = transactionRepository,
        onOpenTransfer = onOpenTransfer,
        onOpenSource = onOpenTransferSource,
        // Off the UI thread: matching and refreshing the views take a while on a large database, and the
        // form shows a moving progress bar meanwhile.
        onFillIn = { payslip ->
            withContext(ioDispatcher) {
                importTypedPayslip(payslip, false, importEngine, csvImportRepository, importDirectoryService)
            }
            onTransactionsImported()
        },
        onEdit = { original, edited ->
            withContext(ioDispatcher) {
                PayslipEditor(
                    transferSourceRepository,
                    csvImportRepository,
                    accountRepository,
                    tradeRepository,
                    maintenance,
                    importEngine,
                ).replace(
                    original,
                    edited,
                    importTyped = { payslip, edit ->
                        importTypedPayslip(payslip, edit, importEngine, csvImportRepository, importDirectoryService)
                    },
                ) { file ->
                    val restored =
                        importDirectoryService.applyCsvImportAll(
                            importDirectoryService.planCsvImportAll(listOf(file)),
                            sourceAccountOverride = null,
                            onProgress = {},
                        )
                    check(restored.filesImported == 1) { "The original P60 couldn't be restored: re-import its file." }
                }
            }
            onTransactionsImported()
        },
        pdfOf = { original ->
            withContext(ioDispatcher) {
                val editor =
                    PayslipEditor(
                        transferSourceRepository,
                        csvImportRepository,
                        accountRepository,
                        tradeRepository,
                        maintenance,
                        importEngine,
                    )
                findPdfEditTarget(
                    csvImportRepository,
                    editor.ownTransfers(original),
                    ownFile = { editor.fileOf(original) },
                    describes = original::isDescribedBy,
                )
            }
        },
        manualEntry = { target, initial, onDismiss ->
            PdfManualEntryHost(
                importId = target.importId,
                own = target.own,
                supersedes = target.supersedes,
                initial = initial,
                onDismiss = onDismiss,
                onSaved = {
                    onTransactionsImported()
                    onDismiss()
                },
                csvImportRepository = csvImportRepository,
                transactionRepository = transactionRepository,
                accountRepository = accountRepository,
                tradeRepository = tradeRepository,
                maintenance = maintenance,
                importEngine = importEngine,
                importDirectoryService = importDirectoryService,
            )
        },
    )
}

@Composable
private fun P60Tab(
    onOpenTab: (ImportTab) -> Unit,
    importDirectoryService: ImportDirectoryService,
    csvImportRepository: CsvImportReadRepository,
    accountRepository: AccountReadRepository,
    transactionRepository: TransactionReadRepository,
    tradeRepository: TradeReadRepository,
    transferSourceRepository: TransferSourceReadRepository,
    maintenance: Maintenance,
    importEngine: ImportEngine,
    onTransactionsImported: () -> Unit,
    onOpenTransferSource: (TransferId) -> Unit,
) {
    val uiStateStore = LocalUiStateStore.current
    P60Screen(
        transactionRepository = transactionRepository,
        onOpenPayslip = { payslip ->
            selectPayslip(uiStateStore, payslip)
            onOpenTab(ImportTab.PAYSLIPS)
        },
        onOpenSource = onOpenTransferSource,
        onFillIn = { p60 ->
            withContext(ioDispatcher) {
                importTypedP60(p60, false, importEngine, csvImportRepository, importDirectoryService)
            }
            onTransactionsImported()
        },
        onEdit = { original, edited ->
            withContext(ioDispatcher) {
                P60Editor(
                    transferSourceRepository,
                    csvImportRepository,
                    accountRepository,
                    tradeRepository,
                    maintenance,
                    importEngine,
                ).replace(
                    original,
                    edited,
                    importTyped = { p60, edit ->
                        importTypedP60(p60, edit, importEngine, csvImportRepository, importDirectoryService)
                    },
                ) { file ->
                    val restored =
                        importDirectoryService.applyCsvImportAll(
                            importDirectoryService.planCsvImportAll(listOf(file)),
                            sourceAccountOverride = null,
                            onProgress = {},
                        )
                    check(restored.filesImported == 1) { "The original P60 couldn't be restored: re-import its file." }
                }
            }
            onTransactionsImported()
        },
        pdfOf = { original ->
            withContext(ioDispatcher) {
                val editor =
                    P60Editor(
                        transferSourceRepository,
                        csvImportRepository,
                        accountRepository,
                        tradeRepository,
                        maintenance,
                        importEngine,
                    )
                findPdfEditTarget(
                    csvImportRepository,
                    editor.ownTransfers(original),
                    ownFile = { editor.fileOf(original) },
                    describes = { _, lines -> original.isDescribedBy(lines) },
                )
            }
        },
        manualEntry = { target, initial, onDismiss ->
            PdfManualEntryHost(
                importId = target.importId,
                own = target.own,
                supersedes = target.supersedes,
                initial = initial,
                onDismiss = onDismiss,
                onSaved = {
                    onTransactionsImported()
                    onDismiss()
                },
                csvImportRepository = csvImportRepository,
                transactionRepository = transactionRepository,
                accountRepository = accountRepository,
                tradeRepository = tradeRepository,
                maintenance = maintenance,
                importEngine = importEngine,
                importDirectoryService = importDirectoryService,
            )
        },
    )
}

/** Stages a payslip a person typed (or edited) and imports it with UK Payslips, as a PDF of its lines would be. */
private suspend fun importTypedPayslip(
    payslip: ManualPayslip,
    edited: Boolean,
    importEngine: ImportEngine,
    csvImportRepository: CsvImportReadRepository,
    importDirectoryService: ImportDirectoryService,
) = importTyped("payslip", "UK Payslips", importEngine, csvImportRepository, importDirectoryService) {
    stageManualPayslip(importEngine, payslip, edited)
}

/** Stages a P60 a person typed (or edited) and imports it with UK P60, as a PDF of its lines would be. */
private suspend fun importTypedP60(
    p60: ManualP60,
    edited: Boolean,
    importEngine: ImportEngine,
    csvImportRepository: CsvImportReadRepository,
    importDirectoryService: ImportDirectoryService,
) = importTyped("P60", "UK P60", importEngine, csvImportRepository, importDirectoryService) {
    stageManualP60(importEngine, p60, edited)
}

private suspend fun importTyped(
    what: String,
    strategy: String,
    importEngine: ImportEngine,
    csvImportRepository: CsvImportReadRepository,
    importDirectoryService: ImportDirectoryService,
    stage: suspend () -> CsvImportId,
) {
    val staged = stage()
    val plan =
        try {
            val import = checkNotNull(csvImportRepository.getImport(staged).first()) { "The $what wasn't staged" }
            importDirectoryService.planCsvImportAll(listOf(import))
        } catch (expected: Exception) {
            // Planning failed before anything was booked, so the staged document must not wait for a later import run.
            if (expected is CancellationException) throw expected
            importEngine.deleteCsvImport(staged)
            throw expected
        }
    val result = importDirectoryService.applyCsvImportAll(plan, sourceAccountOverride = null, onProgress = {})
    // A document no strategy imported is dropped again, so saving it once more stages only one copy.
    if (result.filesImported != 1) importEngine.deleteCsvImport(staged)
    check(result.filesImported == 1) {
        "The $what wasn't imported: install the $strategy strategy from the catalog and save it again."
    }
}

private fun ReconciliationSubTab.label(): String =
    when (this) {
        ReconciliationSubTab.EXTERNAL -> "External Account Reconciliation"
        ReconciliationSubTab.MANUAL -> "Manual Entries"
        ReconciliationSubTab.CARDS -> "Card Last-4"
        ReconciliationSubTab.BALANCES -> "Statement Balances"
    }

/**
 * Sub-tabs under the "Reconciliation" import tab — everything an import leaves for a person to resolve:
 * comparing against an external source's shadow accounts, companion transactions to enter by hand, and
 * card references no account owns yet, and statement balances that disagree with the computed ones.
 */
@Composable
private fun ReconciliationImportsTab(
    subTab: ReconciliationSubTab,
    onSubTabSelected: (ReconciliationSubTab) -> Unit,
    reconciliation: @Composable () -> Unit,
    manualEntries: @Composable () -> Unit,
    cards: @Composable () -> Unit,
    balances: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SecondaryTabRow(selectedTabIndex = subTab.ordinal) {
            ReconciliationSubTab.entries.forEach { entry ->
                Tab(selected = subTab == entry, onClick = { onSubTabSelected(entry) }, text = { Text(entry.label()) })
            }
        }
        when (subTab) {
            ReconciliationSubTab.EXTERNAL -> reconciliation()
            ReconciliationSubTab.MANUAL -> manualEntries()
            ReconciliationSubTab.CARDS -> cards()
            ReconciliationSubTab.BALANCES -> balances()
        }
    }
}

/** Sub-tabs under the "Misc" import tab: pass-through (conduit) config and account mappings. */
@Composable
private fun MiscImportsTab(
    passThroughAccountRepository: PassThroughAccountReadRepository,
    accountMappingRepository: AccountMappingReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    accountMappingExportService: AccountMappingExportService,
    appVersion: AppVersion,
    importEngine: ImportEngine,
    onBrowsePassThroughCatalog: () -> Unit,
    onAccountMappingSaved: OnAccountMappingSaved,
) {
    var subTab by rememberPersistedState("imports.miscSubTab", Int.serializer()) { 0 }
    Column(modifier = Modifier.fillMaxSize()) {
        SecondaryTabRow(selectedTabIndex = subTab) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Pass-through") })
            Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Account Mappings") })
        }
        when (subTab) {
            0 -> {
                PassThroughAccountsScreen(
                    passThroughAccountRepository = passThroughAccountRepository,
                    importEngine = importEngine,
                    appVersion = appVersion,
                    onBrowseCatalog = onBrowsePassThroughCatalog,
                )
            }

            else -> {
                AccountMappingsScreen(
                    accountMappingRepository = accountMappingRepository,
                    accountRepository = accountRepository,
                    categoryRepository = categoryRepository,
                    personRepository = personRepository,
                    accountMappingExportService = accountMappingExportService,
                    appVersion = appVersion,
                    onAccountMappingSaved = onAccountMappingSaved,
                )
            }
        }
    }
}

private val ImportTab.label: String
    get() =
        when (this) {
            ImportTab.FILES -> "Files"
            ImportTab.API -> "API"
            ImportTab.MISC -> "Misc"
            ImportTab.TIMELINE -> "Timeline"
            ImportTab.RECONCILIATION -> "Reconciliation"
            ImportTab.PAYSLIPS -> "Payslips"
            ImportTab.P60 -> "P60"
        }
