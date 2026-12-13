package com.moneymanager.ui.screens.csv

import com.moneymanager.csvimporter.AttributeAccountMatcher
import com.moneymanager.csvimporter.CsvImportResult
import com.moneymanager.csvimporter.ImportPreparation
import com.moneymanager.csvimporter.buildCsvMapper
import com.moneymanager.csvimporter.crossFileLegRows
import com.moneymanager.csvimporter.ensureCryptoAssets
import com.moneymanager.csvimporter.runCsvImport
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountAttribute
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.importFileKind
import com.moneymanager.domain.model.passthrough.PassThroughAccount
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.assetAliasMap
import com.moneymanager.importengineapi.ImportEngine
import kotlinx.coroutines.flow.first

/** Imports [rowsToProcess] of [activeImport] as previewed, first creating the crypto assets the rows name. */
internal suspend fun importWithStrategy(
    form: ApplyStrategyForm,
    strategy: CsvImportStrategy,
    basePrep: ImportPreparation,
    activeImport: CsvImport,
    rowsToProcess: List<CsvRow>,
    accounts: List<Account>,
    currencies: List<Currency>,
    passThroughAccounts: List<PassThroughAccount>,
    accountAttributes: List<AccountAttribute>,
    csvImportRepository: CsvImportReadRepository,
    tradeRepository: TradeReadRepository,
    accountMappingRepository: AccountMappingReadRepository,
    accountRepository: AccountReadRepository,
    cryptoRepository: CryptoReadRepository,
    maintenance: Maintenance,
    importEngine: ImportEngine,
): CsvImportResult {
    val isSqlite = importFileKind(activeImport.originalFileName) == ImportFileKind.SQLITE
    if (isSqlite) requireSqliteQuery(activeImport, strategy, csvImportRepository)
    // Create a crypto asset for every non-fiat ticker in the strategy's currency
    // column before mapping, so crypto rows resolve instead of failing with
    // "Currency not found" (upsert is idempotent). Same step the bulk/re-import
    // paths run; done here at import time (not during the read-only preview).
    val resolvedCrypto =
        ensureCryptoAssets(
            strategy = strategy,
            columns = activeImport.columns,
            fileName = activeImport.originalFileName,
            rows = rowsToProcess,
            currencies = currencies,
            importEngine = importEngine,
            cryptoRepository = cryptoRepository,
        )
    val cryptoAssetsAtPreview = form.cryptoAssets
    form.cryptoAssets = resolvedCrypto
    return runCsvImport(
        csvImport = activeImport,
        rows = rowsToProcess,
        columns = activeImport.columns,
        strategy = strategy,
        basePrep =
            if (resolvedCrypto == cryptoAssetsAtPreview) {
                basePrep
            } else {
                buildCsvMapper(
                    strategy,
                    activeImport.columns,
                    accounts,
                    currencies,
                    form.accountMappings,
                    form.selectedSourceAccountId,
                    passThroughAccounts,
                    form.historicalAccountNames,
                    resolvedCrypto,
                    assetAliases = cryptoRepository.assetAliasMap(),
                    fileName = activeImport.originalFileName,
                ).prepareImport(rowsToProcess)
            },
        foreignFiles = crossFileLegRows(activeImport, strategy, csvImportRepository),
        tradeRepository = tradeRepository,
        selectedExistingAccounts = form.selectedExistingAccounts,
        selectedNewAccountNames = form.selectedNewAccountNames,
        selectedSourceAccountId = form.selectedSourceAccountId,
        currencies = currencies,
        accountMappingRepository = accountMappingRepository,
        accountRepository = accountRepository,
        maintenance = maintenance,
        importEngine = importEngine,
        cryptoAssets = resolvedCrypto,
        // Read now, like the crypto assets above: the preview's copy is empty until it has loaded.
        assetAliases = cryptoRepository.assetAliasMap(),
        passThroughAccounts = passThroughAccounts,
        attributeAccountMatchers = AttributeAccountMatcher.registry(accountAttributes),
    )
}

/** Keep the preview and its row indexes paired with the SELECT that was staged. */
internal suspend fun requireSqliteQuery(
    file: CsvImport,
    strategy: CsvImportStrategy,
    reads: CsvImportReadRepository,
) {
    require(reads.getSqliteFile(file.id)?.stagedQuery == strategy.config.sqliteQuery) {
        "The SQLite file has a different staged query. Reopen the import, or unimport it first if already applied."
    }
    val current = reads.getImport(file.id).first()
    require(current != null && current.fileChecksum == file.fileChecksum && current.columns == file.columns) {
        "The staging changed. Reopen Apply Strategy to refresh the preview."
    }
}
