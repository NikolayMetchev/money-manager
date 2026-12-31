package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.pay.CorrectPayslipRef
import com.moneymanager.presenter.pay.PayFix
import com.moneymanager.presenter.pay.PayLineRow
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.pay.PayVerdict
import com.moneymanager.presenter.pay.PayslipPage
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.pay.SoFarRow
import com.moneymanager.presenter.why.History
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.presenter.why.TransactionWhy
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.ListRow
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
import com.moneymanager.ui.screens.why.WhyAsking
import com.moneymanager.ui.screens.why.historyPart
import com.moneymanager.ui.screens.why.rememberWhyAsking
import com.moneymanager.ui.screens.why.whyPart

@Composable
internal fun PaneScope.PayslipPane(
    pages: PayPages,
    why: WhyPages,
    ref: PayslipRef,
) {
    val result by readCached("pay.details", pages, why, ref) {
        pages.payslip(ref.transaction)?.let { Read(it, why.transaction(ref.transaction), why.history(ref.transaction)) }
    }
    val asking = rememberAsking(ref)
    val whyAsking = rememberWhyAsking(why, ref.transaction)
    ReadContent(result) { read ->
        if (read == null) {
            DetailPage("This payslip is gone", back = back)
        } else {
            PayslipDetails(pages, read, asking, whyAsking)
        }
    }
}

/** A payslip's page, with its Why and History as a transaction. */
private class Read(
    val page: PayslipPage,
    val why: TransactionWhy?,
    val history: History,
)

@Composable
private fun PaneScope.PayslipDetails(
    pages: PayPages,
    read: Read,
    asking: Asking,
    whyAsking: WhyAsking,
) {
    val page = read.page
    val source = page.source + if (page.typed) ", typed by hand" else ""
    var soFarOpen by rememberSaveable(page.transaction) { mutableStateOf(false) }
    val disagrees = page.soFar.any { !it.agrees }
    val actions =
        listOfNotNull(
            PageAction("Correct", writes = true) { open(CorrectPayslipRef(page.transaction)) }.takeIf {
                page.correctable || page.changeable
            },
            PageAction("Go back to what the PDF says", !asking.busy, writes = true) {
                asking.ask { pages.readAsPdfSays(page.transaction) }
            }.takeIf { page.typed && page.correctable },
        )
    DetailPage(
        page.title,
        facts = page.facts,
        actions = actions,
        back = back,
        answer = {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Total("Gross", page.gross)
                Total("Deductions", page.deducted)
                Total("Net", page.net)
            }
            if (page.gross == null) Remark("It gives no gross pay")
        },
        verdict = page.verdicts.map { verdictLine(pages, page, it, asking) },
        why = read.why?.let { whyPart(it, source, whyAsking) { ref -> open(ref) } },
        history = historyPart(read.history, whyAsking, { open(ChangeRef(it)) }) { open(it) },
    ) {
        item("shares") {
            Section("Where it went") { SharesBar(page.shares, page.sharesSay) }
        }
        lines("Earnings", page.earnings, page.gross, "Gross", this@PayslipDetails)
        lines("Deductions", page.deductions, page.deducted, "Deductions", this@PayslipDetails)
        if (page.onTop.isNotEmpty()) {
            lines("On top of the pay, from ${page.title}", page.onTop, page.onTopTotal, "Together", this@PayslipDetails)
        }
        if (page.soFar.isNotEmpty()) {
            item("so far") {
                Folded(
                    "So far this year",
                    soFarOpen || disagrees,
                    { soFarOpen = it },
                    Modifier.padding(top = 10.dp),
                    says = page.soFarSays,
                    named = true,
                ) {
                    SoFarTable(page.soFar)
                }
            }
        }
        netPay(pages, page, asking, this@PayslipDetails)
    }
}

private fun LazyListScope.lines(
    title: String,
    rows: List<PayLineRow>,
    total: Figure?,
    totalName: String,
    scope: PaneScope,
) {
    if (rows.isEmpty()) return
    item(title) {
        Section(title, Modifier.padding(top = 10.dp)) {
            for (row in rows) {
                ListRow(
                    row.name,
                    about = listOf(row.note, if (title == "Earnings") "" else row.account).filter { it.isNotEmpty() }.joinToString("  ·  "),
                    amounts = listOf(row.amount),
                    onClick = { scope.open(SourcePlaceRef(row.leg, row.line)) },
                )
            }
            if (total != null) ListRow(totalName, amounts = listOf(total))
        }
    }
}

@Composable
private fun Total(
    name: String,
    figure: Figure?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Words(name, style = Theme.type.small, color = Theme.colours.quiet)
        if (figure == null) Words("–") else AmountText(figure, style = Theme.type.answer.copy(fontSize = Theme.type.name.fontSize))
    }
}

@Composable
private fun SoFarTable(rows: List<SoFarRow>) {
    val columns =
        listOf(
            TableColumn<SoFarRow>("", weight = 1.6f) { Words(it.figure) },
            TableColumn<SoFarRow>("Before", atEnd = true) { Words(it.before, style = Theme.type.amount) },
            TableColumn<SoFarRow>("+ this", atEnd = true) { Words(it.adds, style = Theme.type.amount) },
            TableColumn<SoFarRow>("= expected", atEnd = true) { Words(it.expected, style = Theme.type.amount) },
            TableColumn<SoFarRow>("printed", atEnd = true) {
                Words(
                    it.printed.ifEmpty { "–" },
                    style = Theme.type.amount,
                    color = if (it.agrees) Theme.colours.ink else Theme.colours.wrong,
                )
            },
        )
    Column {
        TableHeading(columns)
        for (row in rows) TableRow(columns, row)
    }
}

private fun LazyListScope.netPay(
    pages: PayPages,
    page: PayslipPage,
    asking: Asking,
    scope: PaneScope,
) {
    if (page.net == null) return
    item("net pay") {
        Section("Net pay", Modifier.padding(top = 10.dp)) {
            val bank = page.bankRecord
            if (bank != null) {
                ListRow(page.received, amounts = listOfNotNull(page.net), onClick = { scope.open(TransactionRef(page.transaction)) })
                return@Section
            }
            Words("No bank has it yet")
            for (choice in page.possible) {
                ListRow(choice.says, amounts = listOf(choice.amount))
                if (choice.right) {
                    TextAction(
                        PageAction("This is the net pay", !asking.busy, writes = true) {
                            asking.ask { pages.netPay(page.record, choice.record, true) }
                        },
                    )
                } else {
                    Remark("Its amount isn't the net pay")
                }
            }
        }
    }
}

private fun PaneScope.verdictLine(
    pages: PayPages,
    page: PayslipPage,
    verdict: PayVerdict,
    asking: Asking,
): VerdictLine {
    val action =
        when (verdict.fix) {
            PayFix.NONE -> {
                null
            }

            PayFix.FILL_MISSING -> {
                page.missingBefore?.let { ref -> PageAction("Fill in", writes = true) { open(ref) } }
            }

            PayFix.CORRECT -> {
                PageAction("Correct it", writes = true) { open(CorrectPayslipRef(page.transaction)) }
            }

            PayFix.NOT_NET_PAY -> {
                page.bankRecord?.let { bank ->
                    PageAction("It isn't", !asking.busy, writes = true) { asking.ask { pages.netPay(page.record, bank, false) } }
                }
            }
        }
    return VerdictLine(verdict.standing, verdict.says, actions = listOfNotNull(action))
}
