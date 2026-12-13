package com.moneymanager.ui.screens.csv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import co.touchlab.kermit.Logger
import com.moneymanager.csvimporter.restageForStrategy
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.accountmapping.AccountMapping
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.importengineapi.ImportEngine
import kotlinx.coroutines.flow.first

private val logger = Logger.withTag("ApplyStrategyDialog")

/** What has been picked in the apply dialog, and what it has loaded. */
internal class ApplyStrategyForm {
    var selectedStrategy by mutableStateOf<CsvImportStrategy?>(null)
    var selectedSourceAccountId by mutableStateOf<AccountId?>(null)
    var accountMappings by mutableStateOf<List<AccountMapping>>(emptyList())
    var historicalAccountNames by mutableStateOf<Map<String, AccountId>>(emptyMap())
    var selectedExistingAccounts by mutableStateOf<Map<String, AccountId>>(emptyMap())
    var selectedNewAccountNames by mutableStateOf<Map<String, String>>(emptyMap())
    var isImporting by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)

    // Already-existing crypto assets, so the preview resolves crypto tickers that were created by an
    // earlier import. Brand-new tickers are created at import time, not during the read-only
    // preview. Refreshed after a successful import.
    var cryptoAssets by mutableStateOf<List<CryptoAsset>>(emptyList())
    var assetAliases by mutableStateOf<Map<String, String>>(emptyMap())

    /**
     * Strategies whose SOURCE_ACCOUNT mapping resolves per-row (e.g. by currency) need no
     * user-selected source account; the mapping decides the account for each row.
     */
    val strategyHasPerRowSource: Boolean
        get() {
            val mapping = selectedStrategy?.config?.fieldMappings?.get(TransferField.SOURCE_ACCOUNT)
            return mapping != null && mapping !is HardCodedAccountMapping
        }
}

/** A SQLite file's staging by the chosen strategy's query, and the rows it gave. */
@Composable
internal fun rememberSqlitePreview(
    form: ApplyStrategyForm,
    csvImport: CsvImport,
    csvImportRepository: CsvImportReadRepository,
    importEngine: ImportEngine,
): Pair<CsvImport, List<CsvRow>>? {
    var sqlitePreview by remember(form.selectedStrategy, csvImport.id, csvImport.fileChecksum) {
        mutableStateOf<Pair<CsvImport, List<CsvRow>>?>(null)
    }
    LaunchedEffect(form.selectedStrategy, csvImport.id, csvImport.fileChecksum) {
        val strategy = form.selectedStrategy?.takeIf { it.config.sqliteQuery != null } ?: return@LaunchedEffect
        form.errorMessage = null
        try {
            val current = csvImportRepository.getImport(csvImport.id).first() ?: return@LaunchedEffect
            val staged = restageForStrategy(current, strategy, csvImportRepository, importEngine)
            val stagedRows = csvImportRepository.getImportRows(staged.id, limit = staged.rowCount.coerceAtLeast(1), offset = 0)
            requireSqliteQuery(staged, strategy, csvImportRepository)
            sqlitePreview = staged to stagedRows
        } catch (failure: IllegalArgumentException) {
            logger.e(failure) { "SQLite preview failed: ${failure.message}" }
            form.errorMessage = "SQLite preview failed: ${failure.message}"
        }
    }
    return sqlitePreview
}
