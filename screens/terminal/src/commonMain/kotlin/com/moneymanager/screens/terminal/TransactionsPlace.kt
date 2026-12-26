package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.ui.Color
import com.jakewharton.mosaic.ui.TextStyle
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.pages.frame.PersonChoice
import com.moneymanager.pages.frame.filteredPeople
import com.moneymanager.pages.transactions.ListModel
import com.moneymanager.pages.transactions.RowModel

private const val NEAR = 5

internal val TRANSACTIONS_KEYS =
    listOf(
        KeyBinding("/", "Search"),
        KeyBinding("f  t", "From and to a date"),
        KeyBinding("j", "Jump to a date"),
        KeyBinding("a", "Only one asset"),
        KeyBinding("p", "Filter by person"),
        KeyBinding("x", "Clear the filters"),
        KeyBinding("Enter", "Open the transaction"),
    )

private class TransactionsRead(
    val list: ListModel,
    val totals: String,
    val people: List<PersonChoice>,
    val chosen: Set<Long>,
)

@Composable
internal fun TransactionsPlace(scope: PlaceScope) {
    val state = scope.session.transactionsState
    val pages = scope.pages
    val chosen = pages.chosenPeople
    val read =
        read(pages.ledger, state.filter, state.window, chosen) {
            val people = pages.people.people()
            val filtered = filteredPeople(chosen, people)
            val filter = state.filter.copy(people = filtered)
            TransactionsRead(pages.transactions.read(filter, state.window), pages.transactions.totals(filter), people, filtered)
        }
    val value = read.value
    val width = scope.width

    fun lineOf(row: RowModel): Line {
        val left = "  ${row.name}" + if (row.note.isEmpty()) "" else " · ${row.note}"
        val open: () -> Unit = {
            if (row.waiting) {
                scope.prompter.warn("It isn't counted yet: answer it in To do, in the app")
            } else {
                scope.session.openTransaction(row.id)
            }
        }
        return Line(
            columns(left, row.amounts.joinToString("  "), width),
            key = row.key,
            style = if (row.struck) TextStyle.Dim else TextStyle.Unspecified,
            color = if (row.waiting) Color.Yellow else Color.Unspecified,
            open = open,
        )
    }

    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            buildList {
                var date = ""
                for (row in value.list.rows) {
                    if (row.date != date) {
                        date = row.date
                        add(heading(date))
                    }
                    add(lineOf(row))
                }
                if (value.list.rows.isEmpty()) add(note("No transactions."))
                value.list.lookedTo?.let { add(note("Looked back to $it: PgDn looks further")) }
            }
        }

    // Rows are read and dropped as an end comes near, and the chosen one stays chosen.
    val list = value?.list
    val older = list?.older != null && state.cursor.nearness(lines, fromStart = false) < NEAR
    val newer = list?.newer != null && state.cursor.nearness(lines, fromStart = true) < NEAR
    LaunchedEffect(list, older, newer) {
        if (older) {
            state.window = checkNotNull(list.older)
        } else if (newer) {
            state.window = checkNotNull(list.newer)
        }
    }

    val filter = state.filter
    val filters =
        listOfNotNull(
            filter.from?.let { "from $it" },
            filter.to?.let { "to $it" },
            filter.text.takeIf { it.isNotEmpty() }?.let { "'$it'" },
            filter.asset?.let { "one asset" },
            value?.chosen?.takeIf { it.isNotEmpty() }?.let { ids ->
                value.people.filter { it.id in ids }.joinToString(" and ") { it.name }
            },
        ).joinToString(" · ")
    val header = listOf(heading(columns("Transactions", filters, width)), note(value?.totals.orEmpty()))

    fun keys(event: KeyEvent): Boolean {
        when (event.key) {
            "/" -> {
                scope.ask("Search", state.filter.text) { state.narrow(state.filter.copy(text = it)) }
            }

            "f" -> {
                scope.askDate("From", state.filter.from) { state.narrow(state.filter.copy(from = it)) }
            }

            "t" -> {
                scope.askDate("To", state.filter.to) { state.narrow(state.filter.copy(to = it)) }
            }

            "j" -> {
                scope.askDate("Jump to", null) { date -> date?.let(state::jump) }
            }

            "a" -> {
                scope.act {
                    val assets = pages.setup.assets().map { it.id to it.symbol }
                    val chosenAsset = (state.filter.asset as? AssetKey.Linked)?.id
                    scope.session.pick("Asset", assets, setOfNotNull(chosenAsset), single = true) { picked ->
                        state.narrow(state.filter.copy(asset = picked.singleOrNull()?.let { AssetKey.Linked(it) }))
                    }
                }
            }

            "p" -> {
                value?.let { current ->
                    scope.session.pick("People", current.people.map { it.id to it.name }, current.chosen) {
                        pages.choosePeople(it)
                        state.narrow(state.filter)
                    }
                }
            }

            "x" -> {
                state.narrow(TransactionFilter())
            }

            "PageDown" -> {
                if (list?.further != null && state.cursor.nearness(lines, fromStart = false) < NEAR) {
                    state.window = checkNotNull(list.further)
                }
                return false
            }

            else -> {
                return false
            }
        }
        return true
    }

    Page(header, lines, state.cursor, width, scope.height, ::keys)
}
