package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.pages.why.FactPart
import com.moneymanager.pages.why.History
import com.moneymanager.pages.why.TransactionWhy

internal val TRANSACTION_KEYS =
    listOf(
        KeyBinding("Enter", "Show or hide what a line rests on"),
        KeyBinding("o", "Open the account of an amount, at this payment"),
        KeyBinding("Esc", "Back"),
    )

private class TransactionRead(
    val why: TransactionWhy,
    val history: History,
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
            pages.why.transaction(transaction)?.let { TransactionRead(it, pages.why.history(transaction)) }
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
        event.key == "o"
    }
}
