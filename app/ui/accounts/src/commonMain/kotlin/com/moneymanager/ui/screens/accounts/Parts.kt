package com.moneymanager.ui.screens.accounts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.accounts.About
import com.moneymanager.presenter.accounts.AboutLine
import com.moneymanager.presenter.accounts.AccountPage
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.BalanceChart
import com.moneymanager.presenter.accounts.Payment
import com.moneymanager.presenter.accounts.Payments
import com.moneymanager.presenter.accounts.StatementSays
import com.moneymanager.presenter.accounts.YearPaid
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.screens.why.SaidRow

private val CHART_HEIGHT = 120.dp

internal fun LazyListScope.worthPart(page: AccountPage) {
    for (worth in page.worth) {
        item("worth ${worth.worth.asset}") {
            Section("Worth", Modifier.padding(bottom = 10.dp)) {
                ListRow("Paid in", amounts = listOf(worth.paidIn))
                ListRow(worth.says, amounts = listOf(worth.worth))
                worth.older.forEach { Remark(it) }
            }
        }
    }
}

internal fun LazyListScope.paidPart(page: AccountPage) {
    for (paid in page.paid) {
        item("paid ${paid.total.asset}") {
            Section(paid.title, Modifier.padding(bottom = 12.dp)) {
                AmountText(paid.total, Modifier.padding(vertical = 4.dp), Theme.type.answer, Theme.type.name, whole = true)
                paid.years.forEach { Year(it) }
            }
        }
    }
}

@Composable
private fun Year(year: YearPaid) {
    var open by rememberSaveable(year.year + year.amount.asset) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.padding(vertical = 5.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            Words(year.year, style = Theme.type.name)
            Box(Modifier.weight(1f)) {
                if (year.part > 0f) Box(Modifier.fillMaxWidth(year.part.coerceAtMost(1f)).height(8.dp).background(Theme.colours.quiet))
            }
            AmountText(year.amount)
        }
        if (open) year.months.forEach { [month, amount] -> ListRow(month, amounts = listOf(amount)) }
    }
}

internal fun LazyListScope.chartPart(read: State<PageRead<BalanceChart?>>) {
    val chart = (read.value as? PageRead.Ready)?.value ?: return
    item("chart") {
        if (Theme.smallScreen) {
            var open by rememberSaveable { mutableStateOf(false) }
            Folded("Chart", open, { open = it }) { ChartDrawing(chart) }
        } else {
            ChartDrawing(chart)
        }
    }
}

@Composable
private fun ChartDrawing(chart: BalanceChart) {
    val line = Theme.colours.ink
    val grid = Theme.colours.rule
    val dot = Theme.colours.accent
    Column(Modifier.padding(vertical = 8.dp)) {
        Words("Up to ${chart.top}, down to ${chart.bottom}", style = Theme.type.small, color = Theme.colours.quiet)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT)
                .semantics { contentDescription = "Balance in ${chart.asset} from ${chart.from} to ${chart.to}" },
        ) {
            fun at(
                across: Float,
                up: Float,
            ) = Offset(across * size.width, size.height - up * size.height)
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height))
            val path = Path()
            chart.line.forEachIndexed { index, point ->
                val here = at(point.across, point.up)
                if (index == 0) {
                    path.moveTo(here.x, here.y)
                } else {
                    // The level holds until the next payment.
                    path.lineTo(here.x, at(point.across, chart.line[index - 1].up).y)
                    path.lineTo(here.x, here.y)
                }
            }
            drawPath(path, line, style = Stroke(1.5.dp.toPx()))
            chart.dots.forEach { drawCircle(dot, 3.dp.toPx(), at(it.across, it.up)) }
        }
        Row(Modifier.fillMaxWidth()) {
            Words(chart.from, Modifier.weight(1f), Theme.type.small, Theme.colours.quiet)
            Words(chart.to, style = Theme.type.small, color = Theme.colours.quiet)
        }
    }
}

/** What a list of payments can be asked for beyond what it shows. */
internal class ReadMore(
    val older: () -> Unit,
    val newer: () -> Unit,
)

internal fun LazyListScope.paymentLines(
    scope: PaneScope,
    read: PageRead<Payments>,
    more: ReadMore,
    /** The transaction that the list was opened at, which is marked until another is chosen. */
    at: Long? = null,
) {
    val payments = (read as? PageRead.Ready)?.value ?: return
    if (payments.newer) item("newer") { TextAction(PageAction("Show newer", run = more.newer)) }
    if (payments.lines.isEmpty()) item("no payments") { Empty("No payments") }
    items(payments.lines.size, { payments.lines[it].key }) { index ->
        when (val line = payments.lines[index]) {
            is Payment -> {
                val above = payments.lines.take(index).lastOrNull { it is Payment } as Payment?
                if (above?.month != line.month) Section(line.month, Modifier.padding(top = 10.dp)) {}
                ListRow(
                    line.name,
                    about = line.about,
                    date = line.day,
                    amounts = line.amounts,
                    amountFees = line.amountFees,
                    fees = line.fees,
                    after = line.after,
                    struck = line.struck,
                    chosen = scope.chosen?.let { it == TransactionRef(line.transaction) } ?: (line.transaction == at),
                    onClick = { scope.open(TransactionRef(line.transaction)) },
                )
            }

            is StatementSays -> {
                Remark(line.says, Modifier.padding(vertical = 6.dp), line.standing)
            }
        }
    }
    val looked = payments.lookedTo
    if (payments.more) {
        item("older") {
            if (looked == null) {
                TextAction(PageAction("Show older", run = more.older))
            } else {
                Notice("Looked back to $looked", action = PageAction("Look further", run = more.older))
            }
        }
    }
}

internal fun LazyListScope.aboutPart(
    scope: PaneScope,
    pages: AccountsPages,
    about: PageRead<About?>,
    asking: Asking,
    onMove: (AboutLine) -> Unit,
    onAdd: () -> Unit,
) {
    val shown = (about as? PageRead.Ready)?.value ?: return
    for (section in shown.sections) {
        item("about ${section.title}") {
            Section(section.title, Modifier.padding(bottom = 10.dp)) {
                for (line in section.lines) {
                    val opens = line.opens
                    if (opens != null) {
                        LinkRow(line.value, onClick = { scope.open(opens) })
                    } else {
                        with(scope) { SaidRow(line.value, line.says, line.sources) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        line.removal?.let { removal ->
                            TextAction(
                                PageAction(if (section.title == "Merged into it") "Undo" else "Take away", !asking.busy, writes = true) {
                                    asking.ask { pages.remove(shown.account, removal) }
                                },
                            )
                        }
                        line.move?.let { TextAction(PageAction("Move", !asking.busy, writes = true) { onMove(line) }) }
                    }
                }
            }
        }
    }
    item("add fact") { TextAction(PageAction("+ Add a name, number, owner or detail", run = onAdd, writes = true)) }
}
