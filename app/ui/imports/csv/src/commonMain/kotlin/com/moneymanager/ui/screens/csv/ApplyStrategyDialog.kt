package com.moneymanager.ui.screens.csv

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import com.moneymanager.csvimporter.CsvImportResult
import com.moneymanager.csvimporter.accountsVisibleTo
import com.moneymanager.csvimporter.buildCreatedAccountNameOverrides
import com.moneymanager.csvimporter.hasBlankNewAccountNames
import com.moneymanager.csvimporter.selectForCsv
import com.moneymanager.csvimporter.supportsFile
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csv.ImportStatus
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.importFileKind
import com.moneymanager.domain.repository.AccountAttributeReadRepository
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PassThroughAccountReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.assetAliasMap
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.components.AccountPicker
import com.moneymanager.ui.components.LoadingTextButton
import com.moneymanager.ui.components.imports.ImportPreviewSection
import com.moneymanager.ui.components.imports.NewAccountResolutionSection
import com.moneymanager.ui.components.imports.StrategySelector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val logger = Logger.withTag("ApplyStrategyDialog")

@Suppress("DuplicatedCode")
@Composable
fun ApplyStrategyDialog(
    csvImportRepository: CsvImportReadRepository,
    tradeRepository: TradeReadRepository,
    csvImport: CsvImport,
    rows: List<CsvRow>,
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    accountMappingRepository: AccountMappingReadRepository,
    accountRepository: AccountReadRepository,
    accountAttributeRepository: AccountAttributeReadRepository,
    categoryRepository: CategoryReadRepository,
    currencyRepository: CurrencyReadRepository,
    personRepository: PersonReadRepository,
    passThroughAccountRepository: PassThroughAccountReadRepository,
    cryptoRepository: CryptoReadRepository,
    maintenance: Maintenance,
    importEngine: ImportEngine,
    onDismiss: () -> Unit,
    onImportComplete: (CsvImportResult) -> Unit,
) {
    val scope = rememberSchemaAwareCoroutineScope()
    val allStrategies by csvImportStrategyRepository
        .getAllStrategies()
        .collectAsStateWithSchemaErrorHandling(initial = emptyList())
    val isSqlite = importFileKind(csvImport.originalFileName) == ImportFileKind.SQLITE
    val strategies = allStrategies.filter { it.supportsFile(csvImport.originalFileName) }
    val allAccounts by accountRepository
        .getAllAccounts()
        .collectAsStateWithSchemaErrorHandling(initial = emptyList())
    val currencies by currencyRepository
        .getAllCurrencies()
        .collectAsStateWithSchemaErrorHandling(initial = emptyList())
    val passThroughAccounts by passThroughAccountRepository
        .getAll()
        .collectAsStateWithSchemaErrorHandling(initial = emptyList())
    val accountAttributes by accountAttributeRepository
        .getAll()
        .collectAsStateWithSchemaErrorHandling(initial = emptyList())

    val form = remember { ApplyStrategyForm() }
    val selectedStrategy = form.selectedStrategy
    var shadowAccounts by remember(selectedStrategy) { mutableStateOf(emptyList<Account>()) }
    LaunchedEffect(selectedStrategy, allAccounts) {
        selectedStrategy?.takeIf { it.config.reconciliation != null }?.let { shadowAccounts = accountRepository.accountsVisibleTo(it) }
    }
    val accounts = if (selectedStrategy?.config?.reconciliation == null) allAccounts else shadowAccounts
    val preview = remember(selectedStrategy, csvImport.id) { ImportPreviewState() }

    // Load account mappings when strategy is selected and pre-populate source account from strategy
    LaunchedEffect(form.selectedStrategy) {
        form.selectedStrategy?.let { strategy ->
            form.accountMappings = accountMappingRepository.getAllMappings().first()
            form.selectedExistingAccounts = emptyMap()
            form.selectedNewAccountNames = emptyMap()
            // Pre-populate source account from the strategy's SOURCE_ACCOUNT mapping if present.
            // This runs whenever the strategy changes, so switching strategies updates the
            // pre-selected source account to match the new strategy's default.
            when (val strategySourceMapping = strategy.config.fieldMappings[TransferField.SOURCE_ACCOUNT]) {
                is HardCodedAccountMapping -> form.selectedSourceAccountId = strategySourceMapping.accountId

                // Per-row mapping: clear any override left over from a previously selected strategy
                null -> Unit

                else -> form.selectedSourceAccountId = null
            }
        }
    }

    // Load former account names (audit history) once, so the preview resolves renamed accounts the
    // same way the actual import will.
    LaunchedEffect(Unit) {
        form.historicalAccountNames = accountRepository.getPreviousAccountNames()
        form.cryptoAssets = cryptoRepository.getAllCryptoAssets().first()
        form.assetAliases = cryptoRepository.assetAliasMap()
    }

    // Auto-select matching strategy when strategies load (filename/content-aware selection)
    LaunchedEffect(strategies, csvImport.columns, rows) {
        if (form.selectedStrategy == null && strategies.isNotEmpty()) {
            val matching =
                if (isSqlite) {
                    val stagedQuery = csvImportRepository.getSqliteFile(csvImport.id)?.stagedQuery
                    strategies.firstOrNull { it.config.sqliteQuery == stagedQuery }
                } else {
                    strategies.selectForCsv(
                        csvImport.originalFileName,
                        csvImport.columns,
                        rows,
                        wholeDocument = importFileKind(csvImport.originalFileName)?.isDocument == true,
                    )
                }
            form.selectedStrategy = matching ?: strategies.firstOrNull()
        }
    }

    val sqlitePreview = rememberSqlitePreview(form, csvImport, csvImportRepository, importEngine)
    val activeImport = sqlitePreview?.first ?: csvImport
    val activeRows = if (isSqlite) sqlitePreview?.second.orEmpty() else rows

    // Filter to only show rows that will be processed: ERROR status or no status (never processed)
    val rowsToProcess = activeRows.filter { row -> row.importStatus == null || row.importStatus == ImportStatus.ERROR }

    PrepareImportPreview(
        form = form,
        preview = preview,
        activeImport = activeImport,
        activeRows = activeRows,
        rowsToProcess = rowsToProcess,
        accounts = accounts,
        currencies = currencies,
        passThroughAccounts = passThroughAccounts,
    )

    val importPreparation = preview.current

    AlertDialog(
        onDismissRequest = { if (!form.isImporting) onDismiss() },
        title = { Text("Apply Import Strategy") },
        text = {
            ApplyStrategyFields(
                form = form,
                preview = preview,
                strategies = strategies,
                csvColumns = activeImport.columns,
                accounts = accounts,
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
            )
        },
        confirmButton = {
            LoadingTextButton(
                onClick = {
                    val strategy = form.selectedStrategy ?: return@LoadingTextButton
                    val basePrep = preview.base ?: return@LoadingTextButton

                    form.isImporting = true
                    form.errorMessage = null

                    scope.launch {
                        try {
                            onImportComplete(
                                importWithStrategy(
                                    form = form,
                                    strategy = strategy,
                                    basePrep = basePrep,
                                    activeImport = activeImport,
                                    rowsToProcess = rowsToProcess,
                                    accounts = accounts,
                                    currencies = currencies,
                                    passThroughAccounts = passThroughAccounts,
                                    accountAttributes = accountAttributes,
                                    csvImportRepository = csvImportRepository,
                                    tradeRepository = tradeRepository,
                                    accountMappingRepository = accountMappingRepository,
                                    accountRepository = accountRepository,
                                    cryptoRepository = cryptoRepository,
                                    maintenance = maintenance,
                                    importEngine = importEngine,
                                ),
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (expected: Exception) {
                            logger.e(expected) { "Import failed: ${expected.message}" }
                            form.errorMessage = "Import failed: ${expected.message}"
                            form.isImporting = false
                        }
                    }
                },
                enabled =
                    !form.isImporting &&
                        form.selectedStrategy != null &&
                        (!isSqlite || sqlitePreview != null) &&
                        (form.selectedSourceAccountId != null || form.strategyHasPerRowSource) &&
                        importPreparation != null &&
                        !hasBlankNewAccountNames(
                            preparation = preview.base,
                            existingAccountSelections = form.selectedExistingAccounts,
                            newAccountNames = form.selectedNewAccountNames,
                        ) &&
                        importPreparation.validTransfers.isNotEmpty(),
                loading = form.isImporting,
                label = "Import ${importPreparation?.validTransfers?.size ?: 0} Transfers",
                loadingIndicatorModifier = Modifier.padding(end = 8.dp),
                showLabelWhenLoading = true,
            )
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !form.isImporting,
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun ApplyStrategyFields(
    form: ApplyStrategyForm,
    preview: ImportPreviewState,
    strategies: List<CsvImportStrategy>,
    csvColumns: List<CsvColumn>,
    accounts: List<Account>,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
    ) {
        // Strategy selector
        StrategySelector(
            strategies = strategies,
            selectedStrategy = form.selectedStrategy,
            onStrategySelected = { form.selectedStrategy = it },
            csvColumns = csvColumns,
            enabled = !form.isImporting,
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Source account selector (hidden when the strategy resolves the source per-row)
        if (!form.strategyHasPerRowSource) {
            AccountPicker(
                selectedAccountId = form.selectedSourceAccountId,
                onAccountSelected = { form.selectedSourceAccountId = it },
                label = "Source Account",
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
                enabled = !form.isImporting,
                isError = form.selectedSourceAccountId == null,
            )

            Spacer(modifier = Modifier.height(16.dp))
        }

        preview.base
            ?.takeIf { it.newAccounts.isNotEmpty() }
            ?.let { basePrep ->
                NewAccountResolutionSection(
                    newAccounts = basePrep.newAccounts.toList(),
                    discoveredMappings = basePrep.validTransfers.flatMap { it.discoveredMappings },
                    accounts = accounts,
                    selectedExistingAccounts = form.selectedExistingAccounts,
                    selectedNewAccountNames = form.selectedNewAccountNames,
                    onSelectionChanged = { accountName, selectedAccountId ->
                        form.selectedExistingAccounts =
                            form.selectedExistingAccounts.toMutableMap().apply {
                                if (selectedAccountId == null) {
                                    remove(accountName)
                                } else {
                                    put(accountName, selectedAccountId)
                                }
                            }
                    },
                    onNewAccountNameChanged = { accountName, newName ->
                        form.selectedNewAccountNames =
                            form.selectedNewAccountNames.toMutableMap().apply {
                                put(accountName, newName)
                            }
                    },
                    enabled = !form.isImporting,
                )
                Spacer(modifier = Modifier.height(16.dp))
            }

        // Import preview
        preview.current?.let { prep ->
            ImportPreviewSection(
                prep = prep,
                renamedNewAccountNames =
                    buildCreatedAccountNameOverrides(
                        preparation = preview.base,
                        existingAccountSelections = form.selectedExistingAccounts,
                        newAccountNames = form.selectedNewAccountNames,
                    ),
            )
        }

        form.errorMessage?.let {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
