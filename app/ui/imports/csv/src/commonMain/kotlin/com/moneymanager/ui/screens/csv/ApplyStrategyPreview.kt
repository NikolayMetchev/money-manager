package com.moneymanager.ui.screens.csv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.moneymanager.csvimporter.buildCsvMapper
import com.moneymanager.csvimporter.buildPendingAccountMappings
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.accountmapping.AccountMapping
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.passthrough.PassThroughAccount

@Composable
internal fun PrepareImportPreview(
    form: ApplyStrategyForm,
    preview: ImportPreviewState,
    activeImport: CsvImport,
    activeRows: List<CsvRow>,
    rowsToProcess: List<CsvRow>,
    accounts: List<Account>,
    currencies: List<Currency>,
    passThroughAccounts: List<PassThroughAccount>,
) {
    fun mapper(
        strategy: CsvImportStrategy,
        previewMappings: List<AccountMapping> = emptyList(),
    ) = buildCsvMapper(
        strategy = strategy,
        columns = activeImport.columns,
        accounts = accounts,
        currencies = currencies,
        accountMappings = form.accountMappings + previewMappings,
        sourceAccountOverride = form.selectedSourceAccountId,
        passThroughAccounts = passThroughAccounts,
        historicalAccountNames = form.historicalAccountNames,
        cryptoAssets = form.cryptoAssets,
        assetAliases = form.assetAliases,
        fileName = activeImport.originalFileName,
    )

    // Prepare baseline import preview from persisted mappings only.
    LaunchedEffect(
        form.selectedStrategy,
        form.selectedSourceAccountId,
        rowsToProcess,
        accounts,
        currencies,
        form.accountMappings,
        form.historicalAccountNames,
        form.cryptoAssets,
        form.assetAliases,
    ) {
        val strategy = form.selectedStrategy ?: return@LaunchedEffect
        // An empty accounts list is fine: the mapper resolves unknown accounts to
        // placeholders and reports them as new accounts to create during import.
        if (currencies.isNotEmpty() && rowsToProcess.isNotEmpty()) {
            try {
                val preparation = mapper(strategy).prepareImport(rowsToProcess)
                preview.base = preparation
                form.selectedExistingAccounts =
                    form.selectedExistingAccounts.filterKeys { selectedName ->
                        preparation.newAccounts.any { account -> account.name == selectedName }
                    }
                form.selectedNewAccountNames =
                    preparation.newAccounts.associate { account ->
                        val existingName = form.selectedNewAccountNames[account.name]
                        account.name to (existingName ?: account.name)
                    }
                form.errorMessage = null
            } catch (expected: Exception) {
                form.errorMessage = "Failed to prepare import: ${expected.message}"
                preview.base = null
                preview.current = null
            }
        } else if (rowsToProcess.isEmpty() && activeRows.isNotEmpty()) {
            // All rows already processed successfully
            form.errorMessage = "All rows have already been imported successfully."
            preview.base = null
            preview.current = null
        }
    }

    // Rebuild preview with any user-selected "map to existing account" overrides.
    LaunchedEffect(
        form.selectedStrategy,
        form.selectedSourceAccountId,
        rowsToProcess,
        accounts,
        currencies,
        form.accountMappings,
        preview.base,
        form.selectedExistingAccounts,
        form.historicalAccountNames,
        form.cryptoAssets,
        form.assetAliases,
    ) {
        val strategy = form.selectedStrategy ?: return@LaunchedEffect
        val basePreparation = preview.base
        if (currencies.isNotEmpty() && rowsToProcess.isNotEmpty() && basePreparation != null) {
            try {
                val previewMappings =
                    buildPendingAccountMappings(
                        preparation = basePreparation,
                        accountSelections = form.selectedExistingAccounts,
                        accountsById = accounts.associateBy { it.id },
                    )
                preview.current = mapper(strategy, previewMappings).prepareImport(rowsToProcess)
                form.errorMessage = null
            } catch (expected: Exception) {
                form.errorMessage = "Failed to prepare import: ${expected.message}"
                preview.current = null
            }
        }
    }
}
