package com.moneymanager.ui.screens.spending

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.spending.CategoryRow
import com.moneymanager.presenter.spending.CurrencyChoice
import com.moneymanager.presenter.spending.MissingRow
import com.moneymanager.presenter.spending.Period
import com.moneymanager.presenter.spending.PeriodKind
import com.moneymanager.presenter.spending.SpendingOverview
import com.moneymanager.presenter.spending.SpendingPages
import com.moneymanager.presenter.spending.UncategorisedRef
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.DateInput
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.Icon
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.Symbol
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.forType
import com.moneymanager.ui.components.touchable
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** This many currencies are in sight, and the others behind "More". */
private const val CURRENCIES_IN_SIGHT = 3

/** More lines than this of what may be missing are folded, so that the figures stay in sight. */
private const val MISSING_IN_SIGHT = 2

@Composable
internal fun PaneScope.OverviewPane(
    pages: SpendingPages,
    state: SpendingState,
) {
    val started by read(pages) { pages.start() }
    val start = (started as? PageRead.Ready)?.value
    val period = state.period ?: start
    if (period == null) {
        ReadContent(started) {}
        return
    }
    val result by read(pages, period, state.currency, people) { pages.overview(period, state.currency, people) }
    PageColumn(Modifier.fillMaxWidth()) {
        PageHeading("Spending", back = back)
        PeriodChoice(pages, state, period)
        // The page of the payments says it itself, when it is up beside this one.
        if (chosen !is UncategorisedRef) SaveNotices(pages)
        ReadContent(result) { overview -> Overview(state, overview) }
    }
}

/** The period with a step to each side, and what a period is made of. */
@Composable
private fun PeriodChoice(
    pages: SpendingPages,
    state: SpendingState,
    period: Period,
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Step(Icon.LEFT, "The period before") { state.period = period.previous() }
            Words(period.title, Modifier.padding(horizontal = 8.dp), Theme.type.heading)
            Step(Icon.RIGHT, "The period after") { state.period = period.next() }
        }
        Choices(PeriodKind.entries, period.kind, { kind ->
            val last = period.span.to
            state.period =
                when (kind) {
                    PeriodKind.MONTH -> Period.month(minOf(last, pages.today()))
                    PeriodKind.YEAR -> Period.year(last.year)
                    PeriodKind.DATES -> Period.dates(period.span.from, last)
                }
        }, { it.label })
    }
    if (period.kind == PeriodKind.DATES) {
        var from by rememberSaveable(period) { mutableStateOf(period.from) }
        var to by rememberSaveable(period) { mutableStateOf(period.to) }
        val today = pages.today()
        val first = typedDate(from, today)
        val last = typedDate(to, today)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
            DateInput(from, { from = it }, today, Modifier.width(140.dp.forType()), label = "From")
            DateInput(to, { to = it }, today, Modifier.width(140.dp.forType()), label = "To")
            TextAction(
                PageAction("Show", first != null && last != null) {
                    if (first != null && last != null) state.period = Period.dates(first, last)
                },
            )
        }
    }
}

@Composable
private fun Step(
    icon: Icon,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .touchable(30.dp)
            .width(30.dp.forType()),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Symbol(icon, Theme.colours.accent, size = 18.dp)
    }
}

@Composable
private fun PaneScope.Overview(
    state: SpendingState,
    overview: SpendingOverview,
) {
    if (overview.nothingAdded) {
        Empty("Nothing has been added", actions = listOf(PageAction("Add a file") { goTo(Place.SOURCES) }))
        return
    }
    val currency = overview.currency
    if (currency == null) {
        val nearest = overview.nearest
        Empty(
            "No payments in ${overview.period.title}",
            actions = listOfNotNull(nearest?.let { PageAction("Show ${it.title}") { state.period = it } }),
        )
        Missing(overview)
        return
    }
    Currencies(state, overview.currencies, currency)
    Totals(overview.cameIn, overview.wentOut, overview.left)
    overview.soFar?.let { Remark(it) }
    Missing(overview)
    overview.chart?.let { chart ->
        if (Theme.smallScreen) {
            var open by rememberSaveable { mutableStateOf(false) }
            Folded("Month by month", open, { open = it }, named = true) { ColumnChart(state, chart) }
        } else {
            ColumnChart(state, chart)
        }
    }
    if (overview.noneCategorised) {
        LinkRow("Say what these were", { open(UncategorisedRef()) })
    }
    Section("Went out", aside = overview.than) {
        if (overview.went.isEmpty()) Remark("Nothing went out", Modifier.padding(vertical = 8.dp))
        CategoryTree(overview.went)
    }
    Section("Came in", aside = overview.than) {
        if (overview.came.isEmpty() && overview.pay.isEmpty()) Remark("Nothing came in", Modifier.padding(vertical = 8.dp))
        for (pay in overview.pay) {
            AmountRow(
                pay.name,
                pay.amount,
                pay.change,
                pay.about,
                onClick = {
                    val only = pay.payslips.singleOrNull()
                    if (only != null) open(PayslipRef(only)) else goTo(Place.PAY)
                },
            )
        }
        CategoryTree(overview.came)
    }
}

@Composable
private fun Currencies(
    state: SpendingState,
    currencies: List<CurrencyChoice>,
    chosen: CurrencyChoice,
) {
    if (currencies.size < 2) return
    val first = currencies.take(CURRENCIES_IN_SIGHT)
    val shown = if (chosen in first) first else first.dropLast(1) + chosen
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Choices(shown, chosen, { state.currency = it.key }, { it.symbol })
        if (currencies.size > shown.size) {
            PickerButton("More", { query ->
                PickerRows(
                    currencies
                        .filter { it !in shown && it.symbol.contains(query.trim(), ignoreCase = true) }
                        .map { PickerRow(it.symbol) { state.currency = it.key } },
                )
            })
        }
    }
}

@Composable
private fun Totals(
    cameIn: Figure?,
    wentOut: Figure?,
    left: Figure?,
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ([name, figure] in listOf("Came in" to cameIn, "Went out" to wentOut, "Left over" to left)) {
            if (figure == null) continue
            Column {
                Words(name, style = Theme.type.small, color = Theme.colours.quiet)
                AmountText(figure, style = Theme.type.longAnswer, assetStyle = Theme.type.small, whole = true, color = Theme.colours.ink)
            }
        }
    }
}

@Composable
private fun PaneScope.Missing(overview: SpendingOverview) {
    if (overview.missing.size <= MISSING_IN_SIGHT) {
        MissingRows(overview.missing)
    } else {
        var open by rememberSaveable { mutableStateOf(false) }
        Folded("${overview.missing.size} things may be missing", open, { open = it }, named = true) { MissingRows(overview.missing) }
    }
    for (words in overview.leftOut) Remark(words)
}

@Composable
private fun PaneScope.MissingRows(rows: List<MissingRow>) {
    for (row in rows) {
        LinkRow(
            row.words,
            {
                val account = row.account
                if (account != null) open(AccountRef(account)) else goTo(Place.TO_DO)
            },
        )
    }
}

/** The categories, folded to the top ones. */
@Composable
internal fun PaneScope.CategoryTree(rows: List<CategoryRow>) {
    var unfolded by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    val low = rows.flatMap { it.all() }.minOfOrNull { minOf(it.bar, it.mark) }?.coerceAtMost(0f) ?: 0f

    @Composable
    fun level(
        level: List<CategoryRow>,
        depth: Int,
    ) {
        for (row in level) {
            val key = row.category ?: (CategoryRow.NOT_SAID - 1)
            val open = key in unfolded
            val ref = row.opens
            AmountRow(
                row.name,
                row.amount,
                row.change,
                row.note,
                depth = depth,
                bar = BarLengths(row.bar, row.mark, low),
                unfolded = open.takeIf { row.children.isNotEmpty() },
                onUnfold = { unfolded = if (open) unfolded - key else unfolded + key },
                chosen = ref != null && chosen == ref,
                onClick = ref?.let { { open(it) } },
            )
            if (open) level(row.children, depth + 1)
        }
    }
    level(rows, 0)
}

private fun CategoryRow.all(): List<CategoryRow> = listOf(this) + children.flatMap { it.all() }

/** How long the bar of a row is, where the period before ends, and how far below nothing the longest of the list goes. */
internal data class BarLengths(
    val bar: Float,
    val mark: Float,
    val low: Float,
)

/** A name and its figure, with what changed under it, and a bar across. */
@Composable
internal fun AmountRow(
    name: String,
    amount: Figure,
    change: String,
    about: String,
    depth: Int = 0,
    bar: BarLengths? = null,
    unfolded: Boolean? = null,
    onUnfold: () -> Unit = {},
    chosen: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = (depth * INDENT).dp), verticalAlignment = Alignment.Top) {
            Column(
                Modifier
                    .width(INDENT.dp)
                    .then(
                        if (unfolded == null) {
                            Modifier
                        } else {
                            Modifier
                                .clickable(role = Role.Button, onClick = onUnfold)
                                .semantics { contentDescription = if (unfolded) "Fold $name" else "Unfold $name" }
                        },
                    ).touchable(38.dp)
                    .padding(top = 10.dp),
            ) {
                if (unfolded != null) Symbol(if (unfolded) Icon.DOWN else Icon.RIGHT, Theme.colours.quiet, size = 12.dp)
            }
            Column(Modifier.weight(1f)) {
                ListRow(name, about = about, amounts = listOf(amount), note = change, chosen = chosen, onClick = onClick)
                if (bar != null) Bar(bar)
            }
        }
        Rule(Modifier.padding(top = 4.dp))
    }
}

private const val INDENT = 22
