package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransferId

/** What a row or the title bar asked to change, and the dialogs still open for it. */
@Stable
internal class TransactionsDialogState {
    var transactionIdToEdit by mutableStateOf<TransferId?>(null)
    var tradeIdToEdit by mutableStateOf<TradeId?>(null)

    /** The account selected for editing. */
    var accountToEdit by mutableStateOf<Account?>(null)

    /** The transfer being broken down by hand. */
    var breakdownWholeId by mutableStateOf<TransferId?>(null)

    /** The row whose delete is awaiting confirmation. */
    var rowToDelete by mutableStateOf<AccountRow?>(null)

    /** Counts the edits made, so the list is read again after each. */
    var refreshTrigger by mutableStateOf(0)
}
