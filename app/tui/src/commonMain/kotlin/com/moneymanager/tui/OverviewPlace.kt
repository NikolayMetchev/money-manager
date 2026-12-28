package com.moneymanager.tui

import androidx.compose.runtime.Composable
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.filteredPeople
import com.moneymanager.presenter.overview.Have
import com.moneymanager.presenter.overview.Waiting
import com.moneymanager.presenter.spending.RecentMonths

internal val OVERVIEW_KEYS =
    listOf(
        KeyBinding("Enter", "Go where the line points"),
        KeyBinding("p", "Filter by person"),
    )

private class OverviewRead(
    val waiting: Waiting,
    val have: Have,
    val newest: String?,
    val spent: RecentMonths?,
)

@Composable
internal fun OverviewPlace(scope: PlaceScope) {
    val pages = scope.pages
    val chosen = pages.chosenPeople
    val read =
        read(pages.ledger, chosen) {
            val people = filteredPeople(chosen, pages.people.people())
            OverviewRead(
                pages.overview.waiting(people),
                pages.overview.have(people),
                pages.overview.newestPayment(),
                pages.overview.spent(people),
            )
        }
    val value = read.value
    val width = scope.width
    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            buildList {
                if (value.have.nothingAdded) {
                    add(note("Nothing has been added yet. Add a file, choose a folder of statements, or connect a bank in Set-up."))
                    add(Line("Go to Sources", key = "sources", open = { scope.session.goTo(Place.SOURCES) }))
                    add(Line("Go to Set-up", key = "set-up", open = { scope.session.goTo(Place.SET_UP) }))
                } else {
                    add(heading("Waiting for you"))
                    val waiting = value.waiting
                    if (waiting.nothing) add(note("Everything has been understood"))
                    if (waiting.number > 0) {
                        val number = if (waiting.number == 1) "1 question" else "${waiting.number} questions"
                        add(Line("  $number in To do", key = "to do", open = { scope.session.goTo(Place.TO_DO) }))
                        waiting.questions.forEach { question ->
                            add(Line("    ${question.title}", key = question.ref, open = { scope.session.open(question.ref) }))
                        }
                    }
                    if (waiting.differing > 0) {
                        val says =
                            if (waiting.differing == 1) {
                                "1 statement balance doesn't agree"
                            } else {
                                "${waiting.differing} statement balances don't agree"
                            }
                        add(Line("  $says", key = "checks", color = ALERT, open = { scope.session.goTo(Place.CHECKS) }))
                    }
                    add(heading("What you have"))
                    value.have.totals.forEach { add(Line(columns("", it.toString(), width))) }
                    val more = value.have.more
                    add(
                        Line(
                            if (more > 0) "  and $more more" else "  Accounts",
                            key = "accounts",
                            open = { scope.session.goTo(Place.ACCOUNTS) },
                        ),
                    )
                    value.newest?.let { add(note("Newest payment $it")) }
                    value.spent?.let { spentLines(scope, it) }
                }
            }
        }
    Page(listOf(heading("Overview")), lines, scope.session.cursor(Place.OVERVIEW), width, scope.height) { event ->
        if (event.key == "p") scope.pickPeople()
        event.key == "p"
    }
}

/** What the money went on, a block for each currency: there is never a total over currencies. */
private fun MutableList<Line>.spentLines(
    scope: PlaceScope,
    months: RecentMonths,
) {
    add(heading("What the money went on"))
    val month = months.month.title.substringBefore(' ')
    val before = months.before.title.substringBefore(' ')

    fun row(
        name: String,
        now: String,
        then: String,
    ) = add(Line(columns(name, "${now.padStart(AMOUNT)} ${then.padStart(AMOUNT)}", scope.width)))
    if (months.currencies.isEmpty()) add(note("Nothing to show yet"))
    months.currencies.forEach { currency ->
        row(currency.symbol, month, before)
        row("  Came in", currency.cameIn.number, currency.cameInBefore.number)
        row("  Went out", currency.wentOut.number, currency.wentOutBefore.number)
        currency.lines.forEach { row("     ${it.name}", it.now.number, it.before.number) }
    }
    months.leftOut.forEach { add(note(it)) }
    add(Line("  All of it in Spending", key = "spending", open = { scope.session.goTo(Place.SPENDING) }))
}

private const val AMOUNT = 14
