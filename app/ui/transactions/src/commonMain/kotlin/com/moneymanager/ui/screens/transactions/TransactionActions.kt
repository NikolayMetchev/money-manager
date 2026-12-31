package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.spending.SpendingCategoryRef
import com.moneymanager.presenter.transactions.RowModel
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.AskDialog
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.screens.why.PageExtras

private enum class Asked { CATEGORY, DIDNT_HAPPEN, REFUND, REMOVE }

/** What the page of [transaction] can do, and the purchase or refunds that it leads to. */
@Composable
internal fun PaneScope.transactionActions(
    pages: TransactionPages,
    transaction: Long,
): PageExtras {
    val result by readCached("transactions.actions", pages, transaction) { pages.actions(transaction) }
    val found = (result as? PageRead.Ready)?.value ?: return PageExtras()
    var asked by remember(transaction) { mutableStateOf<Asked?>(null) }
    val saves by pages.saves.state.collectAsState()
    when (asked) {
        Asked.CATEGORY -> {
            CategoryDialog(pages, transaction) { asked = null }
        }

        Asked.DIDNT_HAPPEN -> {
            DidNotHappenDialog("It didn't happen", onSave = { pages.didNotHappen(transaction, it) }) { asked = null }
        }

        Asked.REFUND -> {
            PurchaseDialog(pages, transaction) { asked = null }
        }

        Asked.REMOVE -> {
            AskDialog(
                "Remove this payment?",
                listOf("Only you typed it. It can be undone."),
                confirm =
                    PageAction("Remove", writes = true) {
                        asked = null
                        pages.remove(transaction)
                        close()
                    },
                cancel = PageAction("Cancel") { asked = null },
            )
        }

        null -> {}
    }
    val actions =
        listOfNotNull(
            PageAction("Change", writes = true) { open(PaymentFormRef(transaction)) },
            if (found.voided) {
                PageAction("It did happen", writes = true) { pages.happened(transaction) }
            } else {
                PageAction("It didn't happen", writes = true) { asked = Asked.DIDNT_HAPPEN }
            },
            PageAction("Join with another", writes = true) { open(JoinRef(transaction)) }.takeIf { !found.voided },
            PageAction("Find the refund", writes = true) { asked = Asked.REFUND }.takeIf { found.mayRefund && found.refundOf == null },
            PageAction("Category", writes = true) { asked = Asked.CATEGORY },
            PageAction("Remove", writes = true) { asked = Asked.REMOVE }.takeIf { found.typed },
        )
    return PageExtras(actions) {
        if (transaction in saves.saving) item { Words("Saving") }
        saves.refused[transaction]?.let { reason ->
            item { Notice("Couldn't save: $reason", action = PageAction("Dismiss") { pages.saves.reopened(transaction) }) }
        }
        if (saves.saved?.key == transaction && saves.saved?.undo != null) {
            item { Notice("Saved", action = PageAction("Undo", writes = true) { pages.saves.undo() }) }
        }
        found.category?.let { category ->
            item { LinkRow("Category: ${category.name}", { open(SpendingCategoryRef(category.id, found.day)) }) }
        }
        found.refundOf?.let { purchase ->
            item { Words("Refunds") }
            item { Linked(purchase) }
            item { TextAction(PageAction("It isn't a refund", writes = true) { pages.refund(transaction, purchase.id, refunds = false) }) }
        }
        if (found.refunds.isNotEmpty()) item { Words("Refunded by") }
        items(found.refunds.size) { Linked(found.refunds[it]) }
    }
}

private fun RowModel.dated(): String = listOf(date, note).filter { it.isNotEmpty() }.joinToString(" · ")

@Composable
private fun PaneScope.Linked(row: RowModel) {
    ListRow(row.name, about = row.dated(), amounts = row.amounts, onClick = { open(TransactionRef(row.id)) })
}

@Composable
private fun PaneScope.CategoryDialog(
    pages: TransactionPages,
    transaction: Long,
    onDone: () -> Unit,
) {
    val result by readCached("transactions.choices", pages) { pages.choices() }
    val choices = (result as? PageRead.Ready)?.value ?: return
    AppDialog("Category", onDismiss = onDone, buttons = { TextAction(PageAction("Cancel", run = onDone)) }) {
        CategoryPicker(null, choices) {
            pages.categorise(transaction, it)
            onDone()
        }
    }
}

@Composable
internal fun DidNotHappenDialog(
    title: String,
    onSave: (String) -> Unit,
    onDone: () -> Unit,
) {
    var reason by remember { mutableStateOf("") }
    AppDialog(
        title,
        onDismiss = onDone,
        buttons = {
            TextAction(PageAction("Cancel", run = onDone))
            TextAction(
                PageAction("Save", enabled = reason.isNotBlank(), writes = true) {
                    onSave(reason)
                    onDone()
                },
            )
        },
    ) {
        Words("It stays in the list, and no balance counts it.")
        TextInput(reason, { reason = it }, "Why")
    }
}

/** Looks for the purchase that [transaction], money that came back, refunds. */
@Composable
fun PaneScope.PurchaseDialog(
    pages: TransactionPages,
    transaction: Long,
    onChosen: () -> Unit = {},
    onDone: () -> Unit,
) {
    val result by readCached("transactions.purchases", pages, transaction) { pages.purchases(transaction) }
    val purchases = (result as? PageRead.Ready)?.value ?: return
    AppDialog("What does this refund?", onDismiss = onDone, buttons = { TextAction(PageAction("Cancel", run = onDone)) }) {
        if (purchases.isEmpty()) Words("No earlier payment fits")
        purchases.forEach { purchase ->
            ListRow(
                purchase.row.name,
                about = purchase.row.dated(),
                amounts = purchase.row.amounts,
                note = purchase.refunded,
                onClick = {
                    onChosen()
                    pages.refund(transaction, purchase.row.id)
                    onDone()
                },
            )
        }
    }
}

/** A save that changes more than the person knows about waits for this. */
@Composable
fun SaveQuestion(pages: TransactionPages) {
    val saves by pages.saves.state.collectAsState()
    val asking = saves.asking ?: return
    AskDialog(
        "This changes more than this payment",
        asking.preview,
        confirm = PageAction("Save", writes = true) { pages.saves.answer(true) },
        cancel = PageAction("Don't save") { pages.saves.answer(false) },
    )
}
