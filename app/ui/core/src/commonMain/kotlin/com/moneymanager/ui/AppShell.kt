package com.moneymanager.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.query.TransactionDetailQuery
import com.moneymanager.remotestorage.sync.SyncState
import com.moneymanager.remotestorage.sync.SyncStatus
import com.moneymanager.ui.components.DefaultCurrencyInitDialog
import com.moneymanager.ui.navigation.ImportTab
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.navigation.mouseButtonNavigation
import com.moneymanager.ui.tasks.LocalTaskManager
import com.moneymanager.ui.tasks.TaskPanel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/** The app's frame around the navigation: bars, the add button, the editing lock and the task panel. */
@Composable
internal fun AppShell(
    app: AppNavigationContext,
    lastImportTab: ImportTab,
    detailQuery: TransactionDetailQuery,
) {
    val host = app.host
    val navigationHistory = app.navigationHistory
    val currentScreen = navigationHistory.currentScreen
    // Multi-device sync state: when the remote is ahead, editing is locked until the user downloads.
    val syncState by (host.remoteController?.syncState ?: remember { MutableStateFlow(SyncState()) }).collectAsState()
    val editingLocked = syncState.editingLocked

    var defaultCurrencyLoaded by remember { mutableStateOf(false) }
    val defaultCurrencyId by host.services.settings.settingsRepository
        .getDefaultCurrencyId()
        .onEach { defaultCurrencyLoaded = true }
        .collectAsStateWithSchemaErrorHandling(initial = null)
    // A new database has no currencies until the catalog's list is installed, so there is nothing to pick yet.
    val hasCurrencies by rememberFlowAsStateWithSchemaErrorHandling(initial = false) {
        host.services.accounts.currencyRepository
            .getAllCurrencies()
            .map { it.isNotEmpty() }
    }

    Scaffold(
        modifier =
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .mouseButtonNavigation(
                    onBack = { navigationHistory.navigateBack() },
                    onForward = { navigationHistory.navigateForward() },
                ),
        topBar = {
            if (currentScreen !is Screen.AccountTransactions) {
                AppTopBar(currentScreen, host.appVersion, host.databaseLocation)
            }
        },
        bottomBar = {
            // A fresh visit to Imports must not reopen a picker left open behind a followed link.
            AppNavigationBar(navigationHistory, lastImportTab, onOpenImports = { app.importsViewState.matchPicker.close() })
        },
        floatingActionButton = {
            // Only show transaction FAB on screens where it makes sense
            val showTransactionFab =
                currentScreen is Screen.Accounts ||
                    currentScreen is Screen.AccountTransactions ||
                    currentScreen is Screen.Categories
            if (showTransactionFab && !editingLocked) {
                AddFloatingButton(app.viewState, defaultCurrencyId)
            }
        },
    ) { paddingValues ->
        Column(modifier = Modifier.padding(paddingValues)) {
            if (editingLocked) {
                EditingLockedBanner(
                    conflict = syncState.status == SyncStatus.CONFLICT,
                    enabled = !syncState.busy,
                    // In a conflict, downloading discards local edits — confirm first (matching
                    // the Settings sync UI). Otherwise the remote is simply ahead: download directly.
                    onDownload = {
                        if (syncState.status == SyncStatus.CONFLICT) {
                            app.viewState.showConflictDownloadConfirm = true
                        } else {
                            host.remoteController?.let { controller -> host.onReplaceDatabase { controller.download(it) } }
                        }
                    },
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AppNavDisplay(app, detailQuery)
                TaskPanel(
                    manager = LocalTaskManager.current,
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp),
                )
            }
        }
    }

    if (defaultCurrencyLoaded && defaultCurrencyId == null && hasCurrencies) {
        DefaultCurrencyInitDialog(
            currencyRepository = host.services.accounts.currencyRepository,
        )
    }

    AppDialogs(host, app.viewState, editingLocked)
}
