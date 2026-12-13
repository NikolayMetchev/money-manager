package com.moneymanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.ui.navigation.ImportTab
import com.moneymanager.ui.navigation.NavigationHistory
import com.moneymanager.ui.navigation.Screen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppTopBar(
    currentScreen: Screen,
    appVersion: AppVersion,
    databaseLocation: DbLocation,
) {
    TopAppBar(
        title = {
            Column {
                Text(currentScreen.title)
                Text(
                    text = listOfNotNull("v${appVersion.value}", LocalBuildLabel.current).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                )
                Text(
                    text = "Database: $databaseLocation",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                )
            }
        },
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
    )
}

/** The bottom bar. [onOpenImports] runs before Imports opens. */
@Composable
internal fun AppNavigationBar(
    navigationHistory: NavigationHistory,
    lastImportTab: ImportTab,
    onOpenImports: () -> Unit,
) {
    val currentScreen = navigationHistory.currentScreen
    NavigationBar {
        NavigationBarItem(
            icon = { Text("\uD83D\uDCB0") },
            label = { Text("Accounts") },
            selected =
                currentScreen is Screen.Accounts ||
                    currentScreen is Screen.AccountTransactions ||
                    currentScreen is Screen.ExchangeOrders ||
                    currentScreen is Screen.ExchangeOrderDetail ||
                    currentScreen is Screen.ExchangeOrderAuditHistory,
            onClick = { navigationHistory.navigateTo(Screen.Accounts()) },
        )
        NavigationBarItem(
            icon = { Text("\uD83D\uDCB1") },
            label = { Text("Assets") },
            selected = currentScreen is Screen.Currencies,
            onClick = { navigationHistory.navigateTo(Screen.Currencies) },
        )
        NavigationBarItem(
            icon = { Text("\uD83D\uDCC1") },
            label = { Text("Categories") },
            selected = currentScreen is Screen.Categories,
            onClick = { navigationHistory.navigateTo(Screen.Categories) },
        )
        NavigationBarItem(
            icon = { Text("\uD83D\uDC65") },
            label = { Text("People") },
            selected = currentScreen is Screen.People || currentScreen is Screen.PeopleScroll,
            onClick = { navigationHistory.navigateTo(Screen.People) },
        )
        NavigationBarItem(
            icon = { Text("\uD83D\uDCC4") },
            label = { Text("Imports") },
            selected =
                currentScreen is Screen.Imports ||
                    currentScreen is Screen.CsvImportDetail ||
                    currentScreen is Screen.CsvStrategies ||
                    currentScreen is Screen.CsvStrategyEditor ||
                    currentScreen is Screen.ApiStrategies ||
                    currentScreen is Screen.ApiStrategyEditor ||
                    currentScreen is Screen.ApiStrategyAuditHistory ||
                    currentScreen is Screen.ApiSessionTraffic ||
                    currentScreen is Screen.ConnectApi,
            onClick = {
                // A fresh visit to Imports must not reopen a picker left open behind a followed link.
                onOpenImports()
                navigationHistory.navigateTo(
                    Screen.Imports(
                        when (currentScreen) {
                            is Screen.ApiSessionTraffic, is Screen.ConnectApi,
                            is Screen.ApiStrategies, is Screen.ApiStrategyEditor,
                            is Screen.ApiStrategyAuditHistory,
                            -> ImportTab.API

                            is Screen.Imports -> currentScreen.tab

                            else -> lastImportTab
                        },
                    ),
                )
            },
        )
        NavigationBarItem(
            icon = { Text("\u2699\uFE0F") },
            label = { Text("Settings") },
            selected = currentScreen is Screen.Settings || currentScreen is Screen.DatabaseSizeBreakdown,
            onClick = { navigationHistory.navigateTo(Screen.Settings) },
        )
    }
}

/** The "+" button, offering what can be booked by hand. */
@Composable
internal fun AddFloatingButton(
    viewState: AppViewState,
    defaultCurrencyId: AssetId?,
) {
    var showAddMenu by remember { mutableStateOf(false) }
    Box {
        FloatingActionButton(onClick = { showAddMenu = true }) {
            Text("+", style = MaterialTheme.typography.headlineLarge)
        }
        DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
            DropdownMenuItem(
                text = { Text("New transaction") },
                onClick = {
                    showAddMenu = false
                    viewState.preSelectedAccountId = viewState.currentlyViewedAccountId
                    viewState.preSelectedAssetId = viewState.currentlyViewedAssetId ?: defaultCurrencyId
                    viewState.showTransactionDialog = true
                },
            )
            DropdownMenuItem(
                text = { Text("New trade") },
                onClick = {
                    showAddMenu = false
                    viewState.showTradeDialog = true
                },
            )
        }
    }
}

/**
 * App-wide banner shown when the remote copy is ahead of this device, so editing is locked until the
 * user downloads. On a [conflict] (both sides changed) downloading discards local changes, so the copy
 * is worded as a warning.
 */
@Composable
internal fun EditingLockedBanner(
    conflict: Boolean,
    enabled: Boolean,
    onDownload: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                text =
                    if (conflict) {
                        "Editing is locked: this database changed on another device and here. " +
                            "Download to continue (your local changes will be discarded)."
                    } else {
                        "Editing is locked: another device updated this database. Download to continue."
                    },
            )
            Button(onClick = onDownload, enabled = enabled) { Text("Download") }
        }
    }
}
