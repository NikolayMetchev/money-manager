package com.moneymanager.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.rememberNavBackStack
import com.moneymanager.database.di.AppServices
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.CryptoCatalogRefresher
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.strategy.StrategyKey
import com.moneymanager.importfilesource.DriveFolderBrowser
import com.moneymanager.importfilesource.ImportFileSourceFactory
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.query.TransactionDetailQuery
import com.moneymanager.remotestorage.sync.RemoteDatabaseController
import com.moneymanager.remotestorage.sync.StrategySyncController
import com.moneymanager.session.SessionImports
import com.moneymanager.session.moveAttributeGroup
import com.moneymanager.session.transactionDetailQuery
import com.moneymanager.strategycatalog.StrategyCatalogController
import com.moneymanager.ui.components.AttributeGroupMover
import com.moneymanager.ui.components.LocalAttributeGroupMover
import com.moneymanager.ui.foundation.LocalCredentialVault
import com.moneymanager.ui.foundation.LocalDeviceId
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.foundation.LocalUiStateStore
import com.moneymanager.ui.foundation.rememberPersistedState
import com.moneymanager.ui.navigation.ImportTab
import com.moneymanager.ui.navigation.NavigationHistory
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.navigation.ScreenSavedStateConfiguration
import com.moneymanager.ui.screens.settings.DatabaseReplacement
import com.moneymanager.ui.screens.setup.SetupWizardScreen
import com.moneymanager.ui.tasks.LocalTaskManager
import com.moneymanager.ui.tasks.rememberTaskManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val LAST_SCREEN_KEY = "lastScreen"
private const val MOVE_ATTRIBUTE_GROUP_TASK_KEY = "move-attribute-group"

/** The screen to reopen on the next start: a top-level one, since the others name rows that may be gone. */
private fun Screen.restorable(): Screen? =
    when (this) {
        is Screen.Accounts -> Screen.Accounts()

        is Screen.Imports, Screen.Currencies, Screen.Categories, Screen.People, Screen.CsvStrategies,
        Screen.ApiStrategies, Screen.Settings,
        -> this

        else -> null
    }

/** What the platform's entry point gives the app. */
internal class AppHost(
    val appVersion: AppVersion,
    val databaseLocation: DbLocation,
    val services: AppServices,
    val onRequestSwitchDatabase: (DbLocation) -> Unit,
    val onReplaceDatabase: (DatabaseReplacement) -> Unit,
    val remoteController: RemoteDatabaseController?,
    val database: MoneyManagerDatabaseWrapper?,
    val strategySyncController: StrategySyncController?,
    val strategyCatalogController: StrategyCatalogController?,
    val importFileSourceFactory: ImportFileSourceFactory?,
    val driveFolderBrowser: DriveFolderBrowser?,
    val cryptoCatalogRefresher: CryptoCatalogRefresher?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneyManagerApp(
    appVersion: AppVersion,
    databaseLocation: DbLocation,
    services: AppServices,
    onRequestSwitchDatabase: (DbLocation) -> Unit,
    onReplaceDatabase: (DatabaseReplacement) -> Unit = {},
    remoteController: RemoteDatabaseController? = null,
    database: MoneyManagerDatabaseWrapper? = null,
    strategySyncController: StrategySyncController? = null,
    strategyCatalogController: StrategyCatalogController? = null,
    importFileSourceFactory: ImportFileSourceFactory? = null,
    driveFolderBrowser: DriveFolderBrowser? = null,
    cryptoCatalogRefresher: CryptoCatalogRefresher? = null,
) {
    val host =
        AppHost(
            appVersion = appVersion,
            databaseLocation = databaseLocation,
            services = services,
            onRequestSwitchDatabase = onRequestSwitchDatabase,
            onReplaceDatabase = onReplaceDatabase,
            remoteController = remoteController,
            database = database,
            strategySyncController = strategySyncController,
            strategyCatalogController = strategyCatalogController,
            importFileSourceFactory = importFileSourceFactory,
            driveFolderBrowser = driveFolderBrowser,
            cryptoCatalogRefresher = cryptoCatalogRefresher,
        )
    ProvideSchemaAwareScope {
        MoneyManagerContent(host)
    }
}

@Composable
private fun MoneyManagerContent(host: AppHost) {
    val services = host.services
    val scope = rememberSchemaAwareCoroutineScope()
    val importsViewState = remember { ImportsViewState() }
    val viewState = remember { AppViewState() }
    val taskManager = rememberTaskManager(scope)
    // One per database: its two services share a write lock, since directory and API runs (which outlive any
    // screen) can run at once and the engine doesn't serialize their writes itself.
    val credentialVault = LocalCredentialVault.current
    val sessionImports =
        remember(services, host.importFileSourceFactory, credentialVault) {
            SessionImports(services, credentialVault, host.importFileSourceFactory)
        }
    val attributeGroupMover =
        remember(sessionImports, taskManager, services) {
            AttributeGroupMover { from, groupKey, to ->
                taskManager.start(MOVE_ATTRIBUTE_GROUP_TASK_KEY, "Move attribute group", "Planning the re-import") {
                    sessionImports.moveAttributeGroup(this, from, groupKey, to).summary()
                }
            }
        }
    val uiStateStore = LocalUiStateStore.current
    val startScreen = remember { uiStateStore?.get(LAST_SCREEN_KEY, Screen.serializer())?.restorable() ?: Screen.Accounts() }
    val backStack = rememberNavBackStack(ScreenSavedStateConfiguration, startScreen)
    var lastImportTab by rememberPersistedState("imports.tab", ImportTab.serializer()) { ImportTab.FILES }
    val navigationHistory = remember(backStack) { NavigationHistory(backStack) }
    val currentScreen = navigationHistory.currentScreen
    LaunchedEffect(currentScreen) { currentScreen.restorable()?.let { uiStateStore?.put(LAST_SCREEN_KEY, Screen.serializer(), it) } }

    // Use schema-error-aware collection for flows that may fail on old databases
    val detailQuery: TransactionDetailQuery = remember(services) { services.transactionDetailQuery() }
    val accounts by services.accounts.accountRepository
        .getAllAccounts()
        .collectAsStateWithSchemaErrorHandling(initial = emptyList())

    // Opens the account view for a clicked transfer, scrolled to it: money flows into the target
    // account for positive amounts and out of the source account for negative ones.
    fun navigateToTransferAccount(
        transferId: TransferId,
        isPositiveAmount: Boolean,
    ) {
        scope.launch {
            val transfer =
                services.transactions.transactionRepository
                    .getTransactionById(transferId.id)
                    .first()
                    ?: return@launch
            val accountId = if (isPositiveAmount) transfer.targetAccountId else transfer.sourceAccountId
            val account = accounts.find { a -> a.id == accountId }
            navigationHistory.navigateTo(
                Screen.AccountTransactions(
                    accountId = accountId,
                    accountName = account?.name ?: accountId.toString(),
                    scrollToTransferId = transferId,
                    // The account opens on its own main asset otherwise, where a transfer in another one isn't listed.
                    selectedAssetId = transfer.amount.asset.id,
                ),
            )
        }
    }

    MaterialTheme {
        CompositionLocalProvider(
            LocalTaskManager provides taskManager,
            LocalDeviceId provides services.deviceId,
            LocalImportEngine provides services.transactions.importEngine,
            LocalAttributeGroupMover provides attributeGroupMover,
        ) {
            val reimportOffers = rememberReimportOffers(sessionImports, taskManager)
            val sourceClicks = rememberSourceClicks(navigationHistory)
            val defaultCurrency = rememberDefaultCurrency(host)
            // Null until the flag has been read: showing the wizard on a `false` we haven't loaded yet would
            // flash it over an already-configured database on every launch.
            val setupWizardCompleted by rememberFlowAsStateWithSchemaErrorHandling(initial = null) {
                services.settings.settingsRepository.isSetupWizardCompleted()
            }
            if (viewState.setupWizardRequested || setupWizardCompleted == false) {
                AppSetupWizard(host, sessionImports, viewState, reimportOffers.onStrategiesUpdated)
            } else {
                val app =
                    AppNavigationContext(
                        host = host,
                        sessionImports = sessionImports,
                        reimportOffers = reimportOffers,
                        navigationHistory = navigationHistory,
                        viewState = viewState,
                        importsViewState = importsViewState,
                        scope = scope,
                        accounts = { accounts },
                        onImportTab = { lastImportTab = it },
                        onTransferClick = ::navigateToTransferAccount,
                        onApiSourceClick = sourceClicks.onApiSourceClick,
                        onCsvSourceClick = sourceClicks.onCsvSourceClick,
                        onSourceClick = sourceClicks.onSourceClick,
                        resetViewedIds = {
                            LaunchedEffect(Unit) {
                                viewState.currentlyViewedAccountId = null
                                viewState.currentlyViewedAssetId = null
                            }
                        },
                    )
                AppShell(app, lastImportTab, detailQuery, defaultCurrency)
            }
        }
    }
}

@Composable
private fun AppSetupWizard(
    host: AppHost,
    sessionImports: SessionImports,
    viewState: AppViewState,
    onStrategiesUpdated: (Set<StrategyKey>) -> Unit,
) {
    SetupWizardScreen(
        onStrategiesUpdated = onStrategiesUpdated,
        services = host.services,
        appVersion = host.appVersion,
        strategyCatalogController = host.strategyCatalogController,
        strategySyncController = host.strategySyncController,
        importFileSourceFactory = host.importFileSourceFactory,
        importDirectoryService = sessionImports.directories,
        apiImportService = sessionImports.apis,
        driveFolderBrowser = host.driveFolderBrowser,
        // The database was chosen just before the wizard on a first run; a manual re-run from
        // Settings leaves the current database alone, so that step isn't part of it.
        includeDatabaseStep = !viewState.setupWizardRequested,
        onFinished = { viewState.setupWizardRequested = false },
    )
}
