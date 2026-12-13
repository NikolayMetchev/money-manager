package com.moneymanager.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.ApiRequestId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.opened
import com.moneymanager.query.TransactionDetailQuery
import com.moneymanager.session.SessionImports
import com.moneymanager.ui.navigation.ImportTab
import com.moneymanager.ui.navigation.NavigationHistory
import com.moneymanager.ui.navigation.Screen
import kotlinx.coroutines.CoroutineScope

/** What every screen's navigation entry is built from. */
internal class AppNavigationContext(
    val host: AppHost,
    val sessionImports: SessionImports,
    val reimportOffers: ReimportOffers,
    val navigationHistory: NavigationHistory,
    val viewState: AppViewState,
    val importsViewState: ImportsViewState,
    val scope: CoroutineScope,
    val accounts: () -> List<Account>,
    /** Remembers the Imports tab last shown, for the bottom bar to return to. */
    val onImportTab: (ImportTab) -> Unit,
    val onTransferClick: (TransferId, Boolean) -> Unit,
    val onApiSourceClick: (ApiSessionId, ApiRequestId, String) -> Unit,
    val onCsvSourceClick: (CsvImportId, Long) -> Unit,
    /** Opens what a source names: its file row, its API item, or the file or session as a whole (a copy's, the row it copies). */
    val onSourceClick: (Source) -> Unit,
    /** Clears the FAB's pre-selection state on screens that don't track a viewed account. */
    val resetViewedIds: @Composable () -> Unit,
)

@Composable
internal fun rememberSourceClicks(navigationHistory: NavigationHistory): SourceClicks =
    remember(navigationHistory) {
        val onApiSourceClick: (ApiSessionId, ApiRequestId, String) -> Unit = { sessionId, requestId, jsonPath ->
            navigationHistory.navigateTo(
                Screen.ApiSessionTraffic(
                    sessionId = sessionId,
                    highlightRequestId = requestId,
                    highlightJsonPath = jsonPath,
                ),
            )
        }
        val onCsvSourceClick: (CsvImportId, Long) -> Unit = { importId, rowIndex ->
            navigationHistory.navigateTo(Screen.CsvImportDetail(importId, rowIndex))
        }
        SourceClicks(onApiSourceClick, onCsvSourceClick) { clicked ->
            when (val source = clicked.opened) {
                is Source.File -> {
                    val rowIndex = source.rowIndex
                    if (rowIndex != null) {
                        onCsvSourceClick(source.importId, rowIndex)
                    } else {
                        navigationHistory.navigateTo(Screen.CsvImportDetail(source.importId))
                    }
                }

                is Source.Api -> {
                    val requestId = source.requestId
                    if (requestId != null) {
                        onApiSourceClick(source.sessionId, requestId, source.jsonPath?.value.orEmpty())
                    } else {
                        navigationHistory.navigateTo(Screen.ApiSessionTraffic(source.sessionId))
                    }
                }

                else -> {}
            }
        }
    }

/** The links back to a record's source; every audit screen shares these. */
internal class SourceClicks(
    val onApiSourceClick: (ApiSessionId, ApiRequestId, String) -> Unit,
    val onCsvSourceClick: (CsvImportId, Long) -> Unit,
    val onSourceClick: (Source) -> Unit,
)

@Composable
internal fun AppNavDisplay(
    app: AppNavigationContext,
    detailQuery: TransactionDetailQuery,
) {
    val services = app.host.services
    val navigationHistory = app.navigationHistory
    NavDisplay(
        backStack = navigationHistory.backStack,
        onBack = { navigationHistory.navigateBack() },
        entryProvider =
            entryProvider {
                // Content keys deliberately ignore volatile params (scroll targets, tabs):
                // replaceCurrentScreen updates them in place and must not recreate the entry.
                accountEntries(this, app)
                referenceDataEntries(this, app)
                settingsEntries(this, app)
                exchangeOrderEntries(
                    entries = this,
                    services = services,
                    accounts = app.accounts,
                    navigationHistory = navigationHistory,
                    onApiSourceClick = app.onApiSourceClick,
                )
                importsEntries(this, app)
                importStrategyEntries(
                    entries = this,
                    services = services,
                    appVersion = app.host.appVersion,
                    strategyCatalogController = app.host.strategyCatalogController,
                    navigationHistory = navigationHistory,
                    offerStrategyReimport = app.reimportOffers.onStrategiesUpdated,
                    onAccountMappingSaved = app.reimportOffers.onAccountMappingSaved,
                    resetViewedIds = app.resetViewedIds,
                )
                importSourceEntries(
                    entries = this,
                    services = services,
                    importDirectoryService = app.sessionImports.directories,
                    apiImportService = app.sessionImports.apis,
                    navigationHistory = navigationHistory,
                    onCsvSourceClick = app.onCsvSourceClick,
                    onTransferClick = app.onTransferClick,
                    onTransactionsImported = { app.viewState.transactionRefreshTrigger++ },
                    resetViewedIds = app.resetViewedIds,
                )
                auditHistoryEntries(
                    entries = this,
                    services = services,
                    accounts = app.accounts,
                    detailQuery = detailQuery,
                    navigationHistory = navigationHistory,
                    onCsvSourceClick = app.onCsvSourceClick,
                    onApiSourceClick = app.onApiSourceClick,
                    onAccountsUnmerged = app.reimportOffers.onAccountsMerged,
                )
            },
    )
}
