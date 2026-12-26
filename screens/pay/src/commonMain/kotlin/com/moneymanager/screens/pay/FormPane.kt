package com.moneymanager.screens.pay

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.queries.PayFigures
import com.moneymanager.core.queries.PayLineKind
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.pay.FormLine
import com.moneymanager.pages.pay.FormTotal
import com.moneymanager.pages.pay.PayForm
import com.moneymanager.pages.pay.PayPages
import com.moneymanager.pages.pay.number
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AmountInput
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.Form
import com.moneymanager.screens.parts.Picker
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.TickBox
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.rememberAsking
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** The one form of payslips and of the documents of a year, filled in from [load]. */
@Composable
internal fun PaneScope.FormPane(
    pages: PayPages,
    ref: PageRef,
    load: suspend () -> PayForm?,
) {
    val result by read(pages, ref) { load() }
    var form by remember(ref) { mutableStateOf<PayForm?>(null) }
    val asking = rememberAsking(ref)
    ReadContent(result) { loaded ->
        // Once it is filled in, what is read again doesn't undo what was typed.
        LaunchedEffect(loaded) { if (form == null) form = loaded }
        val current = form
        if (loaded == null) {
            DetailPage("It can't be filled in", facts = listOf("It takes a payslip of the same job to start from."), back = back)
        } else if (current != null) {
            val today = remember { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
            val problem = current.problem(today)
            DetailPage(current.title, facts = listOf(current.employer, current.from).filter { it.isNotEmpty() }, back = back) {
                item("form") {
                    Form(
                        PageAction("Preview", problem.isEmpty() && !asking.busy, writes = true) {
                            asking.ask({ close() }) { pages.save(current) }
                        },
                        onCancel = { close() },
                    ) {
                        FormFields(current, problem) { form = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormFields(
    form: PayForm,
    problem: String,
    change: (PayForm) -> Unit,
) {
    Row {
        TextInput(form.date, { change(form.copy(date = it)) }, "Pay day", Modifier.weight(1f).padding(end = 12.dp))
        if (!form.document) {
            TextInput(
                form.period,
                { change(form.copy(period = it)) },
                if (form.weekly) "Week" else "Month",
                Modifier.weight(0.5f),
            )
        }
    }
    TextInput(form.taxCode, { change(form.copy(taxCode = it)) }, "Tax code")
    if (!form.document) {
        LineSection("Earnings", form, listOf(PayLineKind.EARNING, PayLineKind.NOT_PAY, PayLineKind.GIVEN_UP, PayLineKind.REFUND), change)
        LineSection("Deductions", form, listOf(PayLineKind.DEDUCTION), change)
        LineSection("On top of the pay", form, listOf(PayLineKind.ON_TOP), change)
    }
    if (form.totals.isNotEmpty()) Totals(form, change)
    if (!form.document) {
        val asset = form.asset
        Words(
            "Gross ${number(form.gross, asset)}  −  ${number(form.deductions, asset)}  =  net ${number(form.net, asset)} ${asset.symbol}",
        )
        if (form.received != null) {
            Remark(form.receivedSays, standing = if (form.receivedAgrees) Standing.AGREES else Standing.DIFFERS)
            if (form.receivedAgrees) {
                TickBox("This is the net pay", form.takeReceived, { change(form.copy(takeReceived = it)) })
            }
        }
    }
    if (problem.isNotEmpty()) Remark(problem)
}

@Composable
private fun LineSection(
    title: String,
    form: PayForm,
    kinds: List<PayLineKind>,
    change: (PayForm) -> Unit,
) {
    Section(title) {
        for (line in form.lines.filter { it.kind in kinds }) FormLineRow(line, form, change)
        TextAction(PageAction("+ Add") { change(form.withLine(kinds.first())) })
    }
}

@Composable
private fun FormLineRow(
    line: FormLine,
    form: PayForm,
    change: (PayForm) -> Unit,
) {
    fun update(changed: FormLine) = change(form.copy(lines = form.lines.map { if (it.id == changed.id) changed else it }))
    val hasAccount = line.kind == PayLineKind.DEDUCTION || line.kind == PayLineKind.ON_TOP
    Column {
        Row(verticalAlignment = Alignment.Bottom) {
            TextInput(
                line.description,
                { update(line.copy(description = it)) },
                "What it is",
                Modifier.weight(1.4f).padding(end = 10.dp),
                placeholder = line.figure,
            )
            AmountInput(line.amount, { update(line.copy(amount = it)) }, form.asset.symbol, Modifier.weight(1f))
            TextAction(PageAction("×") { change(form.copy(lines = form.lines.filter { it.id != line.id })) })
        }
        if (hasAccount) {
            Row(Modifier.padding(start = 16.dp)) {
                AccountPick(line, form, ::update, Modifier.weight(1f).padding(end = 10.dp))
                FigurePick(line, form, ::update, Modifier.weight(1f))
            }
        }
        if (line.changed) Remark("Was ${line.was}")
    }
}

@Composable
private fun AccountPick(
    line: FormLine,
    form: PayForm,
    update: (FormLine) -> Unit,
    modifier: Modifier,
) {
    Picker(
        "To",
        line.account,
        { query ->
            PickerRows(
                form.accounts
                    .filter { it.name.contains(query, ignoreCase = true) }
                    .map { account -> PickerRow(account.name) { update(line.copy(account = account.name)) } },
                listOfNotNull(
                    query.trim().takeIf { it.isNotEmpty() }?.let { typed ->
                        PickerRow("+ Create $typed") { update(line.copy(account = typed)) }
                    },
                ),
            )
        },
        modifier,
    )
}

private val FIGURES =
    listOf("Income tax", "National Insurance", "Pension", "Student loan", "Employer pension", "Employer National Insurance")

@Composable
private fun FigurePick(
    line: FormLine,
    form: PayForm,
    update: (FormLine) -> Unit,
    modifier: Modifier,
) {
    Picker(
        "Counts as",
        line.figure,
        { query ->
            PickerRows(
                (form.totals.map { it.figure } + FIGURES)
                    .distinct()
                    .filter {
                        it != "Gross pay" && it != "Taxable pay" && !it.startsWith(PayFigures.GIVEN_UP_PREFIX) &&
                            it.contains(query, ignoreCase = true)
                    }.map { figure -> PickerRow(figure) { update(line.copy(figure = figure)) } },
                listOf(PickerRow("Nothing") { update(line.copy(figure = "")) }),
            )
        },
        modifier,
    )
}

@Composable
private fun Totals(
    form: PayForm,
    change: (PayForm) -> Unit,
) {
    var open by remember { mutableStateOf(true) }
    Folded(if (form.document) "For the year, as printed" else "So far this year, as printed", open, { open = it }, named = true) {
        for (total in form.totals) TotalRow(total, form, change)
        if (form.totals.any { it.wouldBe != null && it.amount.isBlank() }) {
            TextAction(PageAction("Take all that would be") { change(form.takingWouldBe()) })
        }
    }
}

@Composable
private fun TotalRow(
    total: FormTotal,
    form: PayForm,
    change: (PayForm) -> Unit,
) {
    fun update(amount: String) =
        change(form.copy(totals = form.totals.map { if (it.figure == total.figure) it.copy(amount = amount) else it }))
    Column {
        Row(verticalAlignment = Alignment.Bottom) {
            AmountInput(total.amount, ::update, form.asset.symbol, Modifier.weight(1f), label = total.figure)
            val wouldBe = total.wouldBe
            if (wouldBe != null) {
                TextAction(PageAction("would be ${number(wouldBe, form.asset)}") { update(number(wouldBe, form.asset)) })
            }
        }
        val was = total.was
        if (was != null && was != total.amount) Remark("Was ${was.ifEmpty { "nothing" }}")
    }
}
