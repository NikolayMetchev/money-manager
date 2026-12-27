package com.moneymanager.ui.screens.spending

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.screens.transactions.PurchaseDialog
import com.moneymanager.ui.screens.transactions.SaveQuestion

/** Says of money that came in that it refunds a purchase, with the dialog and the saves of the transaction's page. */
internal class PurchaseFinder(
    private val scope: PaneScope,
    private val transactions: TransactionPages,
) {
    private var looking by mutableStateOf<Long?>(null)

    /** Those that a purchase was chosen for here, as the saves of others are shown where they were made. */
    private var chosen by mutableStateOf(emptySet<Long>())

    /** What was saved last before the latest choice, which may be of the same payment. */
    private var savedBefore by mutableStateOf<Any?>(null)

    @Composable
    fun Action(transaction: Long) {
        TextAction(PageAction("Find the purchase", writes = true) { looking = transaction })
    }

    @Composable
    fun Notices() {
        val saves by transactions.saves.state.collectAsState()
        if (saves.saving.any { it in chosen }) Words("Saving")
        for ([transaction, reason] in saves.refused) {
            if (transaction in chosen) {
                Notice("Couldn't save: $reason", action = PageAction("Dismiss") { transactions.saves.reopened(transaction) })
            }
        }
        val saved = saves.saved
        if (saved?.undo != null && saved !== savedBefore && saved.key in chosen) {
            Notice("Saved the refund", action = PageAction("Undo", writes = true) { transactions.saves.undo() })
        }
    }

    @Composable
    fun Dialogs() {
        looking?.let { transaction ->
            scope.PurchaseDialog(
                transactions,
                transaction,
                onChosen = {
                    savedBefore = transactions.saves.state.value.saved
                    chosen = chosen + transaction
                },
            ) { looking = null }
        }
        SaveQuestion(transactions)
    }
}

@Composable
internal fun PaneScope.purchaseFinder(transactions: TransactionPages): PurchaseFinder =
    remember(transactions) { PurchaseFinder(this, transactions) }
