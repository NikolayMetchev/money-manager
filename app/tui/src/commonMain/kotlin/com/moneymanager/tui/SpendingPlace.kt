package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.importengineapi.CategoryChoice
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.filteredPeople
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.spending.Assignment
import com.moneymanager.presenter.spending.CategoryModel
import com.moneymanager.presenter.spending.CategoryRow
import com.moneymanager.presenter.spending.Chart
import com.moneymanager.presenter.spending.GroupOrder
import com.moneymanager.presenter.spending.PaymentGroup
import com.moneymanager.presenter.spending.Period
import com.moneymanager.presenter.spending.PeriodKind
import com.moneymanager.presenter.spending.SpendingCategoryRef
import com.moneymanager.presenter.spending.SpendingOverview
import com.moneymanager.presenter.spending.UncategorisedRef
import com.moneymanager.presenter.transactions.TransactionListRef
import kotlin.math.abs
import kotlin.math.roundToInt

internal val SPENDING_KEYS =
    listOf(
        KeyBinding("[  ]", "The period before and after"),
        KeyBinding("y", "Months or years"),
        KeyBinding("c", "Another currency"),
        KeyBinding("p", "Filter by person"),
        KeyBinding("Enter", "Open the line"),
    )

private const val BAR_WIDTH = 16
private const val GROUPS = 30
private const val PAYMENTS = 10
private const val MORE_PAYMENTS = 100

/** The period and currency that the pages of Spending share. */
internal class SpendingState {
    var period by mutableStateOf<Period?>(null)
    var currency by mutableStateOf<AssetKey?>(null)
    var wentOut by mutableStateOf(true)
    var allTime by mutableStateOf(false)
    var order by mutableStateOf(GroupOrder.entries.first())
    var shownGroups by mutableStateOf(GROUPS)
    var shownPayments by mutableStateOf(PAYMENTS)
    var unfolded by mutableStateOf(emptySet<String>())
    var unticked by mutableStateOf(emptySet<Long>())
}

/** The month of the latest payment, until another is chosen. */
@Composable
private fun period(scope: PlaceScope): Period? {
    val started = read(scope.pages.ledger) { scope.pages.spending.start() }
    return scope.session.spendingState.period ?: started.value
}

@Composable
internal fun SpendingPlace(scope: PlaceScope) {
    val state = scope.session.spendingState
    val pages = scope.pages
    val period = period(scope)
    val chosen = pages.chosenPeople
    val read =
        read(pages.ledger, period, state.currency, chosen) {
            period?.let { pages.spending.overview(it, state.currency, filteredPeople(chosen, pages.people.people())) }
        }
    val overview = read.value
    val width = scope.width
    val lines = if (overview == null) waitingLines(read) else scope.overviewLines(overview)
    val title = overview?.period?.title ?: "Spending"
    val header = listOf(heading(columns("Spending · $title", overview?.currency?.symbol.orEmpty(), width)))
    Page(header, lines, scope.session.cursor(Place.SPENDING), width, scope.height) { event ->
        scope.periodKeys(event, overview)
    }
}

private fun PlaceScope.periodKeys(
    event: KeyEvent,
    overview: SpendingOverview?,
): Boolean {
    val state = session.spendingState
    val current = overview?.period
    when (event.key) {
        "[" -> {
            current?.let { state.period = it.previous() }
        }

        "]" -> {
            current?.let { state.period = it.next() }
        }

        "y" -> {
            current?.let {
                val first = it.span.from
                state.period = if (it.kind == PeriodKind.MONTH) Period.year(first.year) else Period.month(first)
            }
        }

        "c" -> {
            overview?.let {
                pickOne("Currency", it.currencies.map { c -> c.key to c.symbol }, it.currency?.key) { key -> state.currency = key }
            }
        }

        "p" -> {
            pickPeople()
        }

        else -> {
            return false
        }
    }
    return true
}

private fun PlaceScope.overviewLines(overview: SpendingOverview): List<Line> =
    buildList {
        if (overview.nothingAdded) {
            add(note("Nothing has been added yet"))
            return@buildList
        }
        overview.soFar?.let { add(note(it)) }
        overview.nearest?.let { nearest ->
            add(Line("No payments. Go to ${nearest.title}", key = "nearest", open = { session.spendingState.period = nearest }))
        }
        listOf("Came in" to overview.cameIn, "Went out" to overview.wentOut, "Left" to overview.left).forEach { [name, figure] ->
            if (figure != null) add(Line(columns(name, figure.toString(), width)))
        }
        chartLines(this, overview.chart)
        overview.missing.forEach { missing ->
            add(
                Line(missing.words, key = "missing ${missing.words}", color = ALERT, open = {
                    val account = missing.account
                    if (account != null) session.open(AccountRef(account)) else session.goTo(Place.TO_DO)
                }),
            )
        }
        overview.leftOut.forEach { add(note(it)) }
        if (overview.noneCategorised) {
            add(Line("Say what these were", key = "say", open = { session.open(UncategorisedRef()) }))
        }
        if (overview.went.isNotEmpty()) {
            add(heading("Went out, ${overview.than}"))
            categoryLines(this, overview.went, "")
        }
        if (overview.came.isNotEmpty()) {
            add(heading("Came in"))
            categoryLines(this, overview.came, "")
        }
        if (overview.pay.isNotEmpty()) {
            add(heading("Pay"))
            overview.pay.forEach { pay ->
                add(
                    Line(
                        columns("  ${pay.name} · ${pay.about}", "${pay.amount.number}  ${pay.change}", width),
                        key = "pay ${pay.name}",
                        open = {
                            val only = pay.payslips.singleOrNull()
                            if (only != null) session.open(PayslipRef(only)) else session.goTo(Place.PAY)
                        },
                    ),
                )
            }
        }
        add(Line("Payments without a category", key = "uncategorised", open = { session.open(UncategorisedRef()) }))
    }

private fun PlaceScope.categoryLines(
    lines: MutableList<Line>,
    rows: List<CategoryRow>,
    indent: String,
) {
    rows.forEach { row ->
        val name = "  $indent${row.name}" + if (row.note.isEmpty()) "" else " (${row.note})"
        val bar = "█".repeat((abs(row.bar) * BAR_WIDTH).roundToInt().coerceAtMost(BAR_WIDTH))
        val right = "${row.amount.number.padStart(AMOUNT_WIDTH)} ${row.change.padStart(AMOUNT_WIDTH)} ${bar.padEnd(BAR_WIDTH)}"
        lines
            .add(
                Line(
                    columns(name, right, width),
                    key = "category $indent${row.category} ${row.name}",
                    open = row.opens?.let { { session.open(it) } },
                ),
            )
        categoryLines(lines, row.children, "$indent  ")
    }
}

/** The chart as bars of text, each column's figures beside them. */
private fun PlaceScope.chartLines(
    lines: MutableList<Line>,
    chart: Chart?,
) {
    if (chart == null) return
    lines.add(heading(chart.says))
    chart.columns.forEach { column ->
        val mark = if (column.chosen) "▸" else " "
        val bars =
            column.bars.mapIndexed { index, bar ->
                val length = (abs(bar) * BAR_WIDTH).roundToInt().coerceAtMost(BAR_WIDTH)
                "${chart.series.getOrNull(index).orEmpty()} ${"█".repeat(length).padEnd(BAR_WIDTH)} ${column.figures[index].number}"
            }
        lines.add(
            Line("$mark ${column.label.padEnd(LABEL_WIDTH)} ${bars.joinToString("  ")}", key = "column ${column.name}", open = {
                session.spendingState.period = column.period
            }),
        )
    }
}

private const val AMOUNT_WIDTH = 10
private const val LABEL_WIDTH = 5

@Composable
internal fun SpendingCategoryPlace(
    scope: PlaceScope,
    ref: SpendingCategoryRef,
) {
    val state = scope.session.spendingState
    val pages = scope.pages
    val period = period(scope)
    val chosen = pages.chosenPeople
    val read =
        read(pages.ledger, ref, period, state.currency, chosen) {
            period?.let { pages.spending.category(ref.category, it, state.currency, filteredPeople(chosen, pages.people.people())) }
        }
    val model: CategoryModel? = read.value
    val lines =
        if (model == null) {
            waitingLines(read)
        } else {
            buildList {
                model.soFar?.let { add(note(it)) }
                model.amount?.let { add(Line(it.toString())) }
                add(Line(model.changeWords))
                model.usually?.let { add(note("Usually $it")) }
                scope.chartLines(this, model.chart)
                if (model.smaller.isNotEmpty()) {
                    add(heading("In it"))
                    scope.categoryLines(this, model.smaller, "")
                }
                if (model.paid.isNotEmpty()) add(heading("Who was paid"))
                model.paid.forEachIndexed { index, paid ->
                    add(
                        Line(columns("  ${paid.name} · ${paid.about}", paid.amount.toString(), scope.width), key = "paid $index", open = {
                            scope.session.open(TransactionListRef(paid.filter))
                        }),
                    )
                }
                add(
                    Line("Every payment (${model.payments})", key = "every", open = {
                        scope.session.open(TransactionListRef(model.every))
                    }),
                )
            }
        }
    val header = listOf(heading(columns(model?.let { "${it.name} · ${it.period.title}" } ?: "A category", "", scope.width)))
    Page(header, lines, scope.session.cursor(ref), scope.width, scope.height) { event ->
        val current = model?.period
        when (event.key) {
            "[" -> current?.let { state.period = it.previous() }
            "]" -> current?.let { state.period = it.next() }
        }
        event.key == "[" || event.key == "]"
    }
}

/** The payments without a category, grouped by who was paid. */
@Composable
internal fun UncategorisedPlace(
    scope: PlaceScope,
    ref: UncategorisedRef,
) {
    val state = scope.session.spendingState
    val pages = scope.pages
    val period = period(scope)
    val allTime = state.allTime || ref.allTime
    val span = period.takeUnless { allTime }
    val chosen = pages.chosenPeople
    val read =
        read(pages.ledger, span, chosen) {
            pages.spending.uncategorised(span, filteredPeople(chosen, pages.people.people())) to pages.spending.categories()
        }
    val value = read.value
    val width = scope.width
    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            val [uncategorised, categories] = value
            val model = uncategorised.model(state.wentOut, state.order)
            buildList {
                add(
                    tick("Went out, else what came in", state.wentOut, key = "way") { state.wentOut = it },
                )
                add(tick("All time", allTime, key = "all") { state.allTime = it })
                add(
                    scope.choiceField("Order", state.order.label, GroupOrder.entries.map { it to it.label }, state.order) {
                        state.order = it
                    },
                )
                if (model.count == 0) {
                    add(note("Everything that ${if (state.wentOut) "went out" else "came in"} has a category"))
                } else {
                    add(
                        Line(
                            columns(
                                if (model.count == 1) "1 payment" else "${model.count} payments",
                                model.totals.joinToString("  "),
                                width,
                            ),
                        ),
                    )
                }

                fun give(
                    group: PaymentGroup,
                    choice: CategoryChoice,
                ) = pages.spending.give(group.name, listOf(Assignment(group.records(state.unticked), choice)))
                if (model.suggested.isNotEmpty()) {
                    offer(scope, "Accept all suggestions (${model.suggested.size})") {
                        scope.act {
                            val words = model.suggested.joinToString("; ") { "${it.name}: ${it.suggestion?.name}" }
                            if (scope.prompter.confirm("Give these categories? $words", default = false)) {
                                pages.spending.give(
                                    "the suggestions",
                                    model.suggested.map { group ->
                                        Assignment(
                                            group.records(emptySet()),
                                            CategoryChoice.Existing(checkNotNull(group.suggestion).id),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
                model.groups.take(state.shownGroups).forEach { group ->
                    val open = group.key in state.unfolded
                    add(
                        Line(
                            columns("${if (open) "▾" else "▸"} ${group.name} · ${group.count}", group.totals.joinToString("  "), width),
                            key = "group ${group.key}",
                            open = {
                                state.unfolded = if (open) state.unfolded - group.key else state.unfolded + group.key
                                state.shownPayments = PAYMENTS
                            },
                        ),
                    )
                    val records = group.records(state.unticked)
                    if (!group.unidentified && records.isNotEmpty()) {
                        group.suggestion?.let { suggestion ->
                            offer(scope, "Give ${suggestion.name}", "suggested ${group.key}") {
                                give(group, CategoryChoice.Existing(suggestion.id))
                            }
                        }
                        offer(scope, "Give a category …", "give ${group.key}") {
                            val options =
                                listOf<Pair<Long?, String>>(null to "A new category …") + categories.map { it.id to it.name }
                            scope.pickOne("Category of ${group.name}", options, null, pinned = 1) { id ->
                                if (id != null) {
                                    give(group, CategoryChoice.Existing(id))
                                } else {
                                    scope.ask("Name of the category") { if (it.isNotBlank()) give(group, CategoryChoice.Named(it.trim())) }
                                }
                            }
                        }
                    }
                    if (open) {
                        group.payments.take(state.shownPayments).forEach { payment ->
                            val mark =
                                if (group.unidentified) {
                                    " "
                                } else if (payment.record in state.unticked) {
                                    "[ ]"
                                } else {
                                    "[x]"
                                }
                            add(
                                Line(
                                    columns("    $mark ${payment.date} ${payment.description}", payment.amount.toString(), width),
                                    key = "payment ${group.key} ${payment.transaction} ${payment.record}",
                                    open = {
                                        if (group.unidentified) {
                                            scope.session.openTransaction(payment.transaction)
                                        } else {
                                            state.unticked =
                                                if (payment.record in state.unticked) {
                                                    state.unticked - payment.record
                                                } else {
                                                    state.unticked + payment.record
                                                }
                                        }
                                    },
                                ),
                            )
                            add(
                                Line("        Open it", key = "open ${group.key} ${payment.record}", open = {
                                    scope.session.openTransaction(payment.transaction)
                                }),
                            )
                        }
                        if (group.count > state.shownPayments) {
                            add(Line("    Show more", key = "more ${group.key}", open = { state.shownPayments += MORE_PAYMENTS }))
                        }
                    }
                }
                if (model.groups.size > state.shownGroups) {
                    add(Line("Show more groups", key = "more groups", open = { state.shownGroups += GROUPS }))
                }
                if (pages.spending.saves.state.value.saved
                        ?.undo != null
                ) {
                    offer(scope, "Undo what was just saved") { pages.spending.saves.undo() }
                }
            }
        }
    Page(listOf(heading("No category")), lines, scope.session.cursor(ref), width, scope.height)
}

private fun PaymentGroup.records(unticked: Set<Long>) = payments.map { it.record }.filter { it !in unticked }
