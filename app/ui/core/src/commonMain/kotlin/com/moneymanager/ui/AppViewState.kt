package com.moneymanager.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AssetId
import com.moneymanager.ui.foundation.ReconciliationFocusState
import com.moneymanager.ui.screens.reconciliation.BalanceCheckCache
import com.moneymanager.ui.screens.reconciliation.MatchPickerState
import com.moneymanager.ui.screens.reconciliation.ReconciliationCache
import com.moneymanager.ui.screens.transactions.ManualEntrySuggestionCache

/** What the floating action button, the dialogs it opens and the screens under it share. */
@Stable
internal class AppViewState {
    var showTransactionDialog by mutableStateOf(false)
    var showTradeDialog by mutableStateOf(false)
    var preSelectedAccountId by mutableStateOf<AccountId?>(null)
    var currentlyViewedAccountId by mutableStateOf<AccountId?>(null)
    var preSelectedAssetId by mutableStateOf<AssetId?>(null)
    var currentlyViewedAssetId by mutableStateOf<AssetId?>(null)
    var transactionRefreshTrigger by mutableStateOf(0)
    var setupWizardRequested by mutableStateOf(false)
    var showConflictDownloadConfirm by mutableStateOf(false)
}

/** State of the Imports screens that outlives them, so leaving and coming back costs nothing. */
internal class ImportsViewState {
    val matchPicker = MatchPickerState()
    val reconciliationCache = ReconciliationCache()
    val manualEntrySuggestionCache = ManualEntrySuggestionCache()
    val balanceCheckCache = BalanceCheckCache()
    val reconciliationFocus = ReconciliationFocusState()
}
