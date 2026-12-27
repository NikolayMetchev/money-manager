package com.moneymanager.tui

import androidx.compose.runtime.Composable
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.todo.QuestionPageRef
import com.moneymanager.presenter.transactions.RowModel
import com.moneymanager.presenter.transactions.TransactionActions
import com.moneymanager.presenter.why.FactPart
import com.moneymanager.presenter.why.History
import com.moneymanager.presenter.why.TransactionWhy

internal val TRANSACTION_KEYS =
    listOf(
        KeyBinding("Enter", "Show or hide what a line rests on"),
        KeyBinding("o", "Open the account of an amount, at this payment"),
        KeyBinding("m", "What can be done with the payment"),
        KeyBinding("Esc", "Back"),
    )

private class TransactionRead(
    val why: TransactionWhy,
    val history: History,
    val actions: TransactionActions?,
    val question: QuestionPageRef?,
)

@Composable
internal fun TransactionPlace(
    scope: PlaceScope,
    transaction: Long,
    change: Long? = null,
) {
    val state = scope.session.transactionPages.getOrPut(transaction) { TransactionPageState() }
    val pages = scope.pages
    val width = scope.width
    val read =
        read(pages.ledger, transaction) {
            pages.why.transaction(transaction)?.let {
                TransactionRead(
                    it,
                    pages.why.history(transaction),
                    pages.payments.actions(transaction),
                    pages.toDo.aboutTransaction(transaction),
                )
            }
        }
    val value = read.value

    // A line that Enter opens, with what is under it while it is.
    fun MutableList<Line>.unfolding(
        key: String,
        text: String,
        under: MutableList<Line>.() -> Unit,
    ) {
        val mark = if (key in state.unfolded) "▾" else "▸"
        add(Line("$mark $text", key = key, open = { state.toggle(key) }))
        if (key in state.unfolded) under()
    }

    fun MutableList<Line>.fact(
        key: String,
        label: String,
        fact: FactPart,
    ) = unfolding(key, "$label  ${fact.value}") {
        if (fact.rests.isNotEmpty()) add(note("    ${fact.rests}"))
        for (support in fact.supports) {
            val used = if (support.used) "●" else "○"
            add(Line("    $used ${support.title} says ${support.says}"))
            if (support.note.isNotEmpty()) add(note("      ${support.note}"))
            if (support.joined.isNotEmpty()) add(note("      ${support.joined}"))
            support.records.forEach { add(note("      ${it.source}: ${it.description}")) }
        }
        fact.newer.forEach { add(note("    $it")) }
    }

    val lines =
        if (value == null) {
            if (read.done && read.failure == null) listOf(note("It isn't there any more.")) else waitingLines(read)
        } else {
            buildList {
                val why = value.why
                if (why.didNotHappen.isNotEmpty()) add(heading(why.didNotHappen))
                if (why.exchange.isNotEmpty()) add(heading(why.exchange))
                if (why.price.isNotEmpty()) add(note(why.price))
                if (why.common.isNotEmpty()) add(note(why.common))
                fact("date", "Date", why.dateFact)
                fact("description", "Description", why.descriptionFact)
                why.happenedFact?.let { fact("happened", "Happened", it) }
                add(heading("Amounts"))
                for (amount in why.amounts) {
                    fact("amount ${amount.leg}", amount.account, amount.fact)
                    if (amount.date.isNotEmpty()) add(note("    ${amount.date}"))
                    amount.parts.forEach { [name, figure] -> add(note(columns("    $name", figure.toString(), width))) }
                }
                value.actions?.let { actionsSaid(scope, it) }
                value.question?.let { question ->
                    add(
                        Line(
                            "There is a question about it in To do",
                            key = "question",
                            color = Color.Yellow,
                            open = { scope.session.open(question) },
                        ),
                    )
                }
                if (value.history.lines.isNotEmpty()) add(heading("History"))
                for (entry in value.history.lines) {
                    add(Line("${entry.title} · ${entry.at} · ${entry.device}", key = "change ${entry.change}"))
                    entry.differences.forEach { add(note("    $it")) }
                    entry.copied.forEach { copy ->
                        add(
                            Line(
                                "    ${copy.says}",
                                key = "copy ${entry.change} ${copy.source}",
                                open = { scope.session.open(SourceRef(copy.source)) },
                            ),
                        )
                    }
                    // The entry that a change led here to is unfolded: the payment as it was then.
                    if (entry.change == change) entry.whole.forEach { [name, said] -> add(note("      $name  $said")) }
                }
            }
        }
    if (change != null && change != state.shownChange && value != null) {
        state.shownChange = change
        state.cursor.choose(lines, "change $change")
    }
    val header = listOfNotNull(value?.let { heading(columns(it.why.title, it.why.date, width)) })

    Page(header, lines, state.cursor, width, scope.height) { event ->
        val chosen = lines.getOrNull(state.cursor.chosen(lines))?.key
        val amount = value?.why?.amounts?.firstOrNull { chosen == "amount ${it.leg}" }
        val account = amount?.key as? AccountKey.Linked
        if (event.key == "o" && account != null) scope.session.openAccount(account.id, transaction)
        if (event.key == "m" && value?.actions != null) scope.openTransactionMenu(transaction)
        event.key == "o" || event.key == "m"
    }
}

/** The category of a payment, and what it refunds or is refunded by. */
private fun MutableList<Line>.actionsSaid(
    scope: PlaceScope,
    actions: TransactionActions,
) {
    actions.category?.let { add(note("Category: $it")) }

    fun linked(row: RowModel) =
        add(
            Line(columns("  ${row.name} · ${row.date}", row.amounts.joinToString("  "), scope.width), key = "linked ${row.id}", open = {
                scope.session.openTransaction(row.id)
            }),
        )
    actions.refundOf?.let {
        add(heading("Refunds"))
        linked(it)
    }
    if (actions.refunds.isNotEmpty()) add(heading("Refunded by"))
    actions.refunds.forEach(::linked)
}

// Read when it is asked for: the page may not have read the last save yet, and would offer what no longer applies.
private fun PlaceScope.openTransactionMenu(transaction: Long) =
    act {
        val found = pages.payments.actions(transaction) ?: return@act
        transactionMenu(found, pages.toDo.aboutTransaction(transaction))
    }

private fun PlaceScope.transactionMenu(
    found: TransactionActions,
    question: QuestionPageRef?,
) {
    val payments = pages.payments
    val id = found.id
    menu(
        "This payment",
        listOfNotNull(
            question?.let { PageAction("See in To do") { session.open(it) } },
            PageAction("Change", writes = true) { session.open(PaymentFormRef(id)) },
            if (found.voided) {
                PageAction("It did happen", writes = true) { payments.happened(id) }
            } else {
                PageAction("It didn't happen", writes = true) {
                    ask("Why it didn't happen") { if (it.isNotBlank()) payments.didNotHappen(id, it) }
                }
            },
            PageAction("Join with another", writes = true) { session.open(JoinRef(id)) }.takeIf { !found.voided },
            PageAction("Find the purchase that it refunds", writes = true) { findPurchase(id) }
                .takeIf { found.mayRefund && found.refundOf == null },
            found.refundOf?.let { purchase ->
                PageAction("It isn't a refund", writes = true) { payments.refund(id, purchase.id, refunds = false) }
            },
            PageAction("Category", writes = true) { pickCategory { payments.categorise(id, it) } },
            PageAction("Remove", writes = true) {
                act {
                    if (prompter.confirm("Remove it? Only you typed it, and it can be undone", default = false)) {
                        payments.remove(id)
                        session.back()
                    }
                }
            }.takeIf { found.typed },
        ),
    )
}

private fun PlaceScope.findPurchase(refund: Long) =
    act {
        val found = pages.payments.purchases(refund)
        if (found.isEmpty()) {
            prompter.warn("No earlier payment fits")
        } else {
            val options =
                found.map { purchase ->
                    purchase to
                        listOf(purchase.row.date, purchase.row.name, purchase.row.amounts.joinToString("  "), purchase.refunded)
                            .filter(String::isNotEmpty)
                            .joinToString(" · ")
                }
            pickOne("What does this refund?", options, null) { pages.payments.refund(refund, it.row.id) }
        }
    }

/** Chooses a category, or none. */
internal fun PlaceScope.pickCategory(apply: (Long?) -> Unit) =
    act {
        val categories = pages.payments.choices().categories
        pickOne("Category", listOf<Pair<Long?, String>>(null to "No category") + categories.map { it.id to it.name }, null, apply = apply)
    }
