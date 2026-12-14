package com.moneymanager.ui.screens.apistrategy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.apistrategy.ApiAccountsSource
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.repository.ApiImportStrategyReadRepository
import com.moneymanager.importengineapi.deleteApiStrategy
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.ui.components.DestructiveConfirmDialog
import com.moneymanager.ui.components.imports.StrategyListActions
import com.moneymanager.ui.components.imports.StrategyListScreen
import com.moneymanager.ui.foundation.LocalImportEngine

@Composable
fun ApiStrategiesScreen(
    apiImportStrategyRepository: ApiImportStrategyReadRepository,
    appVersion: AppVersion,
    onBrowseCatalog: () -> Unit = {},
    onBack: () -> Unit = {},
    onCreateStrategy: () -> Unit = {},
    onEditStrategy: (ApiImportStrategyId) -> Unit = {},
    onAuditHistoryClick: (ApiImportStrategy) -> Unit = {},
    onStrategyUpdated: (String) -> Unit = {},
) {
    val importEngine = LocalImportEngine.current
    val strategies by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        apiImportStrategyRepository.getAllStrategies()
    }

    // A parsed import waiting on overwrite confirmation: already reconciled onto the existing row's id
    // (so confirming just calls update), null when no same-named strategy exists.
    var strategyPendingOverwrite by remember { mutableStateOf<ApiImportStrategy?>(null) }

    StrategyListScreen(
        title = "API Import Strategies",
        strategies = strategies,
        actions =
            StrategyListActions(
                name = { it.name },
                details = ::strategyDetails,
                export = { encodeApiStrategy(it, appVersion) },
                exportSuffix = ".api.json",
                import = { strategyPendingOverwrite = importApiStrategy(it, apiImportStrategyRepository, importEngine) },
                delete = { importEngine.deleteApiStrategy(it.id) },
                deleteConsequence = "Credentials using this strategy will no longer be associated with it.",
            ),
        emptyMessage = "No API import strategies yet.\nInstall one from the catalog or click '+ New'.",
        onBack = onBack,
        onBrowseCatalog = onBrowseCatalog,
        onEdit = { onEditStrategy(it.id) },
        onAuditHistory = onAuditHistoryClick,
        onCreate = onCreateStrategy,
    )

    strategyPendingOverwrite?.let { updated ->
        DestructiveConfirmDialog(
            title = "Overwrite Strategy",
            targetName = updated.name,
            confirmQuestion = "Are you sure you want to overwrite",
            consequence = "Its configuration will be replaced with the imported version. This cannot be undone.",
            confirmLabel = "Overwrite",
            failureMessage = "Failed to import strategy",
            onConfirm = {
                if (overwriteApiStrategy(updated, apiImportStrategyRepository, importEngine)) onStrategyUpdated(updated.name)
                strategyPendingOverwrite = null
            },
            onDismiss = { strategyPendingOverwrite = null },
        )
    }
}

private fun strategyDetails(strategy: ApiImportStrategy): List<String> {
    val config = strategy.config
    val auth =
        when {
            config.isSigned -> "signed API key"
            config.tokenExchange != null -> "OAuth client credentials"
            else -> "bearer token"
        }
    val data =
        when (val accounts = config.accounts) {
            is ApiAccountsSource.Single -> {
                "Single account: ${accounts.name}  |  ${config.dataEndpoints.size} data endpoints"
            }

            is ApiAccountsSource.Downloaded -> {
                "Accounts: ${accounts.endpoint.path}  |  Transactions: ${config.bankTransactions?.endpoint?.path.orEmpty()}"
            }
        }
    return listOf("Base URL: ${config.baseUrl}", "Auth: $auth", data)
}
