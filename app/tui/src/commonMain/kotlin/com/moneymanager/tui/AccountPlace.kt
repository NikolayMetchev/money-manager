package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.ui.Color
import com.jakewharton.mosaic.ui.TextStyle
import com.moneymanager.presenter.accounts.AccountPage
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.Payment
import com.moneymanager.presenter.accounts.PaymentFilter
import com.moneymanager.presenter.accounts.PaymentWindow
import com.moneymanager.presenter.accounts.Payments
import com.moneymanager.presenter.accounts.StatementSays
import com.moneymanager.presenter.parts.Standing

/** How close to an end of the list the chosen row has to come for more to be read. */
private const val NEAR = 5

internal val ACCOUNT_KEYS =
    listOf(
        KeyBinding("f  t", "From and to a date"),
        KeyBinding("j", "Jump to a date"),
        KeyBinding("/", "Search the payments"),
        KeyBinding("a", "Only one asset"),
        KeyBinding("x", "Clear the filters"),
        KeyBinding("Enter", "Open the payment"),
        KeyBinding("m", "What can be done with the account"),
        KeyBinding("Esc", "Back"),
    )

private class AccountPageRead(
    val page: AccountPage,
    val payments: Payments,
)

internal fun standingColor(standing: Standing): Color =
    when (standing) {
        Standing.DIFFERS -> Color.Red
        Standing.UNEXPLAINED -> Color.Yellow
        Standing.AGREES -> Color.Green
        Standing.NOT_CHECKED -> Color.Unspecified
    }

@Composable
internal fun AccountPlace(
    scope: PlaceScope,
    ref: AccountRef,
) {
    val state = scope.session.accountPages.getOrPut(ref) { AccountPageState(ref.at) }
    val pages = scope.pages
    val width = scope.width
    val read =
        read(pages.ledger, ref.account, state.filter, state.window) {
            pages.accounts.account(ref.account)?.let {
                AccountPageRead(it, pages.accounts.payments(ref.account, state.filter, state.window))
            }
        }
    val value = read.value
    val payments = value?.payments

    val lines =
        if (value == null) {
            if (read.done && read.failure == null) listOf(note("There is no such account.")) else waitingLines(read)
        } else {
            buildList {
                var month = ""
                for (line in value.payments.lines) {
                    when (line) {
                        is Payment -> {
                            if (line.month != month) {
                                month = line.month
                                add(heading(month))
                            }
                            val about =
                                (listOf(line.name, line.about) + (line.amountFees.flatten() + line.fees).map { "Fee $it" })
                                    .filter(String::isNotEmpty)
                                    .joinToString(" · ")
                            val amounts = line.amounts.joinToString("  ") + "  " + line.after.padStart(AFTER_WIDTH)
                            add(
                                Line(
                                    columns("${line.day.padEnd(DAY_WIDTH)} $about", amounts, width),
                                    key = line.key,
                                    style = if (line.struck) TextStyle.Dim else TextStyle.Unspecified,
                                    open = { scope.session.openTransaction(line.transaction) },
                                ),
                            )
                        }

                        is StatementSays -> {
                            add(Line(line.says, key = line.key, color = standingColor(line.standing)))
                        }
                    }
                }
                if (value.payments.lines.isEmpty()) add(note("No payments."))
                value.payments.lookedTo?.let { add(note("Looked back to $it: PgDn looks further")) }
            }
        }

    LaunchedEffect(payments, state.seek) {
        val wanted = state.seek ?: return@LaunchedEffect
        if (payments != null && lines.any { it.key == wanted }) {
            state.cursor.choose(lines, wanted)
            state.seek = null
        }
    }
    // More is read as an end comes near. A search that stopped looking goes on only when asked.
    val older = payments?.more == true && payments.lookedTo == null && state.cursor.nearness(lines, fromStart = false) < NEAR
    val newer = payments?.newer == true && state.cursor.nearness(lines, fromStart = true) < NEAR
    LaunchedEffect(payments, older, newer) {
        if (payments == null || state.seek != null) return@LaunchedEffect
        if (older) state.window = state.window.copy(older = state.window.older + 1)
        if (newer) state.window = state.window.copy(newer = state.window.newer + 1)
    }

    val page = value?.page
    val header =
        buildList {
            if (page != null) {
                add(heading(columns(page.title, page.balances.joinToString("  "), width)))
                add(note(page.facts.joinToString(" · ")))
                page.verdict.forEach { said ->
                    wrap(said.says, width).forEach { add(Line(it, color = standingColor(said.standing))) }
                }
            }
            val filter = state.filter
            val filters =
                listOfNotNull(
                    filter.from?.let { "from $it" },
                    filter.to?.let { "to $it" },
                    filter.text.takeIf { it.isNotEmpty() }?.let { "'$it'" },
                    filter.asset?.let { "one asset" },
                )
            if (filters.isNotEmpty()) add(note(filters.joinToString(" · ")))
        }.take((scope.height - MIN_ROWS).coerceAtLeast(1))

    fun keys(event: KeyEvent): Boolean {
        val filter = state.filter
        when (event.key) {
            "f" -> {
                scope.askDate("From", filter.from) { state.narrow(state.filter.copy(from = it)) }
            }

            "t" -> {
                scope.askDate("To", filter.to) { state.narrow(state.filter.copy(to = it)) }
            }

            "/" -> {
                scope.ask("Search the payments", filter.text) { state.narrow(state.filter.copy(text = it)) }
            }

            "j" -> {
                scope.askDate("Jump to", null) { date ->
                    val found = date?.let { pages.paymentOn(ref.account, it) }
                    if (found != null) {
                        state.window = PaymentWindow(at = found)
                        state.seek = "payment $found"
                    } else if (date != null) {
                        scope.prompter.warn("Nothing on or before $date")
                    }
                }
            }

            "a" -> {
                page?.let { current ->
                    scope.session.pick("Asset", current.assets.map { it.key to it.symbol }, setOfNotNull(filter.asset), single = true) {
                        state.narrow(state.filter.copy(asset = it.singleOrNull()))
                    }
                }
            }

            "x" -> {
                state.narrow(PaymentFilter())
            }

            "m" -> {
                if (page != null) scope.openAccountMenu(page.account)
            }

            "PageDown" -> {
                // Looks further when a search stopped; the list moves as well.
                if (payments?.lookedTo != null && state.cursor.nearness(lines, fromStart = false) < NEAR) {
                    state.window = state.window.copy(older = state.window.older + 1)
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

private const val DAY_WIDTH = 6
private const val AFTER_WIDTH = 12
private const val MIN_ROWS = 4
