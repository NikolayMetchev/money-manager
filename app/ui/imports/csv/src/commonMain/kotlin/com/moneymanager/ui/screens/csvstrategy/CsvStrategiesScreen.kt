package com.moneymanager.ui.screens.csvstrategy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.database.json.CsvStrategyExportCodec
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.strategy.CsvImportParseResult
import com.moneymanager.domain.strategy.CsvStrategyImportExport
import com.moneymanager.domain.strategy.StrategyLibrary
import com.moneymanager.humanreadable.HumanReadable
import com.moneymanager.importengineapi.deleteCsvStrategy
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.ui.components.imports.StrategyListActions
import com.moneymanager.ui.components.imports.StrategyListScreen
import com.moneymanager.ui.foundation.LocalImportEngine

@Composable
fun CsvStrategiesScreen(
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    currencyRepository: CurrencyReadRepository,
    personRepository: PersonReadRepository,
    csvStrategyImportExport: CsvStrategyImportExport,
    strategyLibrary: StrategyLibrary,
    appVersion: AppVersion,
    onBrowseCatalog: () -> Unit = {},
    onBack: () -> Unit = {},
    onEditStrategy: (CsvImportStrategyId) -> Unit = {},
    onAuditHistoryClick: (CsvImportStrategy) -> Unit = {},
    onStrategyUpdated: (String) -> Unit = {},
) {
    val importEngine = LocalImportEngine.current
    val strategies by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        csvImportStrategyRepository.getAllStrategies()
    }
    // A picked file, waiting for its unresolved references to be resolved.
    var importParseResult by remember { mutableStateOf<CsvImportParseResult?>(null) }

    StrategyListScreen(
        title = "Import Strategies",
        strategies = strategies,
        actions =
            StrategyListActions(
                name = { it.name },
                details = {
                    listOf(
                        "${it.config.identificationColumns.size} identification columns",
                        "${it.config.fieldMappings.size} field mappings",
                        "Updated ${HumanReadable.timeAgo(it.updatedAt)}",
                    )
                },
                export = {
                    CsvStrategyExportCodec.encode(csvStrategyImportExport.toExport(strategy = it, appVersion = appVersion))
                },
                exportSuffix = ".json",
                import = { content ->
                    importParseResult = csvStrategyImportExport.parseExport(CsvStrategyExportCodec.decode(content))
                },
                delete = { importEngine.deleteCsvStrategy(it.id) },
                deleteConsequence = "This action cannot be undone.",
            ),
        emptyMessage =
            """
            |No import strategies yet.
            |To create a strategy, go to Imports → Files,
            |select a file, and click "Create Strategy".
            """.trimMargin(),
        onBack = onBack,
        onBrowseCatalog = onBrowseCatalog,
        onEdit = { onEditStrategy(it.id) },
        onAuditHistory = onAuditHistoryClick,
    )

    importParseResult?.let { parseResult ->
        ImportStrategyDialog(
            appVersion = appVersion,
            onStrategyUpdated = onStrategyUpdated,
            parseResult = parseResult,
            csvImportStrategyRepository = csvImportStrategyRepository,
            strategyLibrary = strategyLibrary,
            accountRepository = accountRepository,
            categoryRepository = categoryRepository,
            currencyRepository = currencyRepository,
            personRepository = personRepository,
            onDismiss = { importParseResult = null },
            onImportSuccess = { importParseResult = null },
        )
    }
}
