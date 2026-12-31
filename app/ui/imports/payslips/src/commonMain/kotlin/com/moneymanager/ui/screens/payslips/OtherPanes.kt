package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.pay.CorrectYearRef
import com.moneymanager.presenter.pay.FillPayslipRef
import com.moneymanager.presenter.pay.MissingPage
import com.moneymanager.presenter.pay.MonthLine
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.pay.PayYearRef
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.pay.PensionRef
import com.moneymanager.presenter.pay.YearFigureRow
import com.moneymanager.presenter.pay.YearPage
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TableColumn
import com.moneymanager.ui.components.TableHeading
import com.moneymanager.ui.components.TableRow
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

@Composable
internal fun PaneScope.MissingPane(
    ref: PageRef,
    load: suspend () -> MissingPage?,
    pages: PayPages,
) {
    val result by readCached("pay.summary", ref) { load() }
    val asking = rememberAsking(ref)
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("It isn't missing any more", back = back)
        } else {
            val missing = page.missing
            DetailPage(
                page.title,
                facts = page.facts,
                actions =
                    listOfNotNull(
                        PageAction("Add the file") { goTo(Place.SOURCES) },
                        PageAction("Fill it in", writes = true) { open(page.fill) },
                        missing?.let {
                            PageAction("There was none", !asking.busy, writes = true) { asking.ask({ close() }) { pages.noPayslip(it) } }
                        },
                    ),
                back = back,
            ) {
                item("says") {
                    Column {
                        for (line in page.says) Words(line)
                        page.payment?.let { payment -> LinkRow(page.paymentSays, { open(TransactionRef(payment)) }) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PaneScope.YearPane(
    pages: PayPages,
    ref: PayYearRef,
) {
    val result by readCached("imports.payslips.year", pages, ref) { pages.year(ref.subject, ref.start) }
    val asking = rememberAsking(ref)
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("There is no pay in this year", back = back)
        } else {
            YearDetails(pages, page, ref, asking)
        }
    }
}

@Composable
private fun PaneScope.YearDetails(
    pages: PayPages,
    page: YearPage,
    ref: PayYearRef,
    asking: Asking,
) {
    var toggled by rememberSaveable(ref.start.toString()) { mutableStateOf(false) }
    val fill = page.fill
    DetailPage(
        page.title,
        facts = page.facts,
        actions =
            listOfNotNull(
                fill?.let { PageAction("Fill in the ${page.documentName}", writes = true) { open(it) } },
                PageAction("Fill in a payslip", writes = true) { open(FillPayslipRef(ref.subject, ref.start)) }
                    .takeIf { page.payslips == 0 },
                PageAction("Correct the ${page.documentName}", writes = true) { open(CorrectYearRef(ref.subject, ref.start)) }
                    .takeIf { page.correctable },
                PageAction("Go back to what the PDF says", !asking.busy, writes = true) {
                    asking.ask { pages.readYearAsPdfSays(ref.subject, ref.start) }
                }.takeIf { page.typedOnPage },
            ),
        back = back,
        verdict = listOf(VerdictLine(page.standing, page.verdict)),
    ) {
        item("figures") { Figures(page) }
        if (page.months.isNotEmpty()) {
            item("months") {
                Folded(
                    "Month by month",
                    toggled != page.monthsOpen,
                    { toggled = it != page.monthsOpen },
                    Modifier.padding(top = 12.dp),
                    named = true,
                ) {
                    Months(this@YearDetails, page)
                }
            }
        }
    }
}

@Composable
private fun Figures(page: YearPage) {
    val columns =
        listOfNotNull(
            TableColumn("", weight = 1.3f) {
                Column {
                    Words(it.figure)
                    Words(it.says, style = Theme.type.small, color = if (it.agrees) Theme.colours.quiet else Theme.colours.wrong)
                }
            },
            TableColumn(page.payslipsHeading, atEnd = true) { Words(it.payslips, style = Theme.type.amount) },
            TableColumn<YearFigureRow>("Last payslip", atEnd = true) { Words(it.last, style = Theme.type.amount) }
                .takeIf { page.figures.any { row -> row.last != "–" } },
            TableColumn(page.documentName, atEnd = true) { Words(it.document, style = Theme.type.amount) },
        )
    Column {
        TableHeading(columns)
        for (row in page.figures) TableRow(columns, row)
    }
}

@Composable
private fun Months(
    scope: PaneScope,
    page: YearPage,
) {
    val figures =
        page.monthFigures.mapIndexed { index, figure ->
            TableColumn<MonthLine>(figure, atEnd = true) { line ->
                val cell = line.cells[index]
                Column {
                    Words(cell.text, style = Theme.type.amount, color = if (cell.marked) Theme.colours.wrong else Theme.colours.ink)
                    if (cell.off.isNotEmpty()) Words(cell.off, style = Theme.type.small, color = Theme.colours.quiet)
                }
            }
        }
    val columns =
        listOf(
            TableColumn<MonthLine>("", weight = 1.4f) { line ->
                Column {
                    Words(line.label)
                    val fill = line.fill
                    if (fill != null) TextAction(PageAction("Fill in", writes = true) { scope.open(fill) })
                }
            },
        ) + figures
    Column {
        TableHeading(columns)
        for (line in page.months) {
            val transaction = line.transaction
            TableRow(
                columns,
                line,
                onClick = transaction?.let { { scope.open(PayslipRef(it)) } },
            )
        }
    }
}

@Composable
internal fun PaneScope.PensionPane(
    pages: PayPages,
    ref: PensionRef,
) {
    val result by readCached("imports.payslips.pension", pages, ref) { pages.pension(ref.account) }
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("Nothing is paid into it", back = back)
        } else {
            DetailPage(
                page.title,
                facts = listOf(page.paidIn.joinToString(" and ") { it.toString() } + " paid in") + page.worth,
                actions = listOf(PageAction("Open the account") { open(AccountRef(page.account)) }),
                back = back,
            ) {
                item("years") {
                    Section("By year") {
                        val columns =
                            listOf(TableColumn<Pair<String, List<String>>>("", weight = 1.4f) { Words(it.first) }) +
                                (page.columns + "Together").mapIndexed { index, name ->
                                    TableColumn(name, atEnd = true) {
                                        Words(it.second[index], style = Theme.type.amount)
                                    }
                                }
                        TableHeading(columns)
                        for (year in page.years) TableRow(columns, year.year to year.amounts + year.together)
                        TableRow(columns, "Total" to page.totals)
                    }
                }
                if ("Before tax" in page.columns) {
                    item("note") { Remark("""'You' was taken off the net pay and 'Before tax' was given up.""") }
                }
            }
        }
    }
}
