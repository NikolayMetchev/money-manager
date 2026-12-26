package com.moneymanager.screens.pay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.queries.PayFigures
import com.moneymanager.core.queries.PayLineKind
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.parts.typedDate
import com.moneymanager.pages.pay.FormLine
import com.moneymanager.pages.pay.FormMode
import com.moneymanager.pages.pay.FormTotal
import com.moneymanager.pages.pay.NewJob
import com.moneymanager.pages.pay.PayForm
import com.moneymanager.pages.pay.PayPages
import com.moneymanager.pages.pay.number
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.frame.PageRead
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AmountInput
import com.moneymanager.screens.parts.Asking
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
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.TickBox
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.rememberAsking
import com.moneymanager.screens.why.drawnPage
import com.moneymanager.screens.why.pdfPage
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** The width from which the page of a PDF is beside the form rather than above it. */
private val BESIDE_FROM = 700.dp

/**
 * The one form of payslips and of the documents of a year, filled in from [load]. Several are the payslips of one page of a
 * PDF, typed together. A page that is corrected is shown with it.
 */
@Composable
internal fun PaneScope.FormPane(
    pages: PayPages,
    why: WhyPages,
    ref: PageRef,
    load: suspend () -> List<PayForm>,
) {
    val result by read(pages, ref) { load() }
    var forms by remember(ref) { mutableStateOf<List<PayForm>?>(null) }
    val asking = rememberAsking(ref)
    ReadContent(result) { loaded ->
        // Once it is filled in, what is read again doesn't undo what was typed.
        LaunchedEffect(loaded) { if (forms == null && loaded.isNotEmpty()) forms = loaded }
        val current = forms
        if (loaded.isEmpty()) {
            DetailPage("It can't be filled in", facts = listOf("There is nothing to start it from."), back = back)
        } else if (current != null) {
            val mode = current.first().mode
            if (mode is FormMode.Correct) {
                BesidePage(why, mode) { page, below -> Forms(pages, current, asking, page, below) { forms = it } }
            } else {
                Forms(pages, current, asking, null, true) { forms = it }
            }
        }
    }
}

/** The page of the PDF beside [form], or above it on a small screen, where it can be folded away. */
@Composable
private fun PaneScope.BesidePage(
    why: WhyPages,
    mode: FormMode.Correct,
    form: @Composable (page: (LazyListScope.() -> Unit)?, below: Boolean) -> Unit,
) {
    var index by remember(mode) { mutableStateOf(mode.pages.first()) }
    var folded by rememberSaveable { mutableStateOf(false) }
    val count by read(why, mode.sourceId) { why.pdfPages(mode.sourceId) }
    val name by read(why, mode.sourceId, "name") { why.pdfName(mode.sourceId) }
    val place by read(why, mode.sourceId, index) { why.pdfPageAt(mode.sourceId, index) }
    val picture = drawnPage(mode.sourceId, (place as? PageRead.Ready)?.value) { why.pdfBytes(mode.sourceId) }
    val pageCount = (count as? PageRead.Ready)?.value ?: 0
    val title = listOf((name as? PageRead.Ready)?.value.orEmpty(), "${index + 1} of $pageCount").filter { it.isNotEmpty() }

    fun LazyListScope.thePage() {
        item("page title") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Words(title.joinToString(" · "), Modifier.weight(1f), Theme.type.name)
                if (index > 0) TextAction(PageAction("Previous") { index-- })
                if (index + 1 < pageCount) TextAction(PageAction("Next") { index++ })
            }
        }
        if (picture != null) pdfPage(picture)
    }
    BoxWithConstraints {
        if (maxWidth >= BESIDE_FROM) {
            Row {
                LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 12.dp)) { thePage() }
                Box(Modifier.weight(1f)) { form(null, false) }
            }
        } else {
            form({
                item("fold") {
                    TextAction(PageAction(if (folded) "Show the page" else "Hide the page") { folded = !folded })
                }
                if (!folded) thePage()
            }, true)
        }
    }
}

@Composable
private fun PaneScope.Forms(
    pages: PayPages,
    forms: List<PayForm>,
    asking: Asking,
    page: (LazyListScope.() -> Unit)?,
    showFacts: Boolean,
    change: (List<PayForm>) -> Unit,
) {
    val today = remember { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    val first = forms.first()
    val problem = forms.firstNotNullOfOrNull { form -> form.problem(today).ifEmpty { null } }.orEmpty()
    DetailPage(
        first.title,
        facts = listOf(first.employer, first.from).filter { showFacts && it.isNotEmpty() },
        back = back,
    ) {
        page?.invoke(this)
        item("form") {
            Form(
                PageAction("Preview", problem.isEmpty() && !asking.busy, writes = true) {
                    asking.ask({ close() }) { pages.save(forms) }
                },
                onCancel = { close() },
            ) {
                for ([index, form] in forms.withIndex()) {
                    if (forms.size > 1) {
                        Words("${index + 1} of ${forms.size}: ${form.employer}", style = Theme.type.heading)
                    }
                    FormFields(form, today) { changed -> change(forms.map { if (it === form) changed else it }) }
                }
                if (problem.isNotEmpty()) Remark(problem)
            }
        }
    }
}

@Composable
private fun FormFields(
    form: PayForm,
    today: LocalDate,
    change: (PayForm) -> Unit,
) {
    form.job?.let { job -> NewJobFields(form, job, today, change) }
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
}

/** Whose pay it is, when there is nothing of the job yet. */
@Composable
private fun NewJobFields(
    form: PayForm,
    job: NewJob,
    today: LocalDate,
    change: (PayForm) -> Unit,
) {
    TextInput(form.employer, { change(form.copy(employer = it)) }, "Employer")
    TextInput(form.employee, { change(form.copy(employee = it)) }, "Employee number")
    TextInput(
        job.yearStarts,
        { change(form.copy(job = job.copy(yearStarts = it))) },
        "The year starts",
        error = "Such as 6 April".takeIf { typedDate(job.yearStarts, today) == null },
    )
    Picker(
        "Paid in",
        form.asset.symbol,
        { query ->
            PickerRows(
                job.assets
                    .filter { it.symbol.contains(query, ignoreCase = true) }
                    .map { asset -> PickerRow(asset.symbol) { change(form.copy(asset = asset)) } },
            )
        },
    )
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
