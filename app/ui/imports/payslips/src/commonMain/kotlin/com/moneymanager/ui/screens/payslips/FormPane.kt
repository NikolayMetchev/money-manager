package com.moneymanager.ui.screens.payslips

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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.TypePayRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.pay.FileChoice
import com.moneymanager.presenter.pay.FormLine
import com.moneymanager.presenter.pay.FormMode
import com.moneymanager.presenter.pay.FormTotal
import com.moneymanager.presenter.pay.FromFile
import com.moneymanager.presenter.pay.NewJob
import com.moneymanager.presenter.pay.PayForm
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.pay.number
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.query.PayFigures
import com.moneymanager.query.PayLineKind
import com.moneymanager.query.PdfPlace
import com.moneymanager.ui.components.AmountInput
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.Picker
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.why.drawnPage
import com.moneymanager.ui.screens.why.pdfPage
import com.moneymanager.ui.screens.why.pdfPageCount
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** The width from which the page of a PDF is beside the form rather than above it. */
private val BESIDE_FROM = 700.dp

/**
 * The one form of payslips and of the documents of a year, filled in from [load]. Several are the payslips of one page of a
 * PDF, typed together. A page that is corrected is shown with it. A form that [onChoice] is for starts again when
 * [variant] changes.
 */
@Composable
internal fun PaneScope.FormPane(
    pages: PayPages,
    why: WhyPages,
    ref: PageRef,
    variant: Any = Unit,
    onChoice: (FileChoice) -> Unit = {},
    load: suspend () -> List<PayForm>,
) {
    val result by readCached("pay.form", pages, ref, variant) { variant to load() }
    var forms by remember(ref, variant) { mutableStateOf<List<PayForm>?>(null) }
    val asking = rememberAsking(ref)
    ReadContent(result) { [of, loaded] ->
        // Once it is filled in, what is read again doesn't undo what was typed.
        LaunchedEffect(loaded, variant) { if (forms == null && of == variant && loaded.isNotEmpty()) forms = loaded }
        val current = forms
        if (loaded.isEmpty()) {
            DetailPage("It can't be filled in", facts = listOf("There is nothing to start it from."), back = back)
        } else if (current != null) {
            val mode = current.first().mode
            if (mode is FormMode.Correct) {
                val typed = current.first().fromFile != null
                BesidePage(
                    why,
                    mode,
                    // A file that nothing read has no page of its own: what is typed is of the one in view.
                    onTurn = { page ->
                        if (typed) forms = current.map { it.copy(mode = mode.copy(pages = listOf(page))) }
                    },
                    saysKept = typed,
                ) { page, below -> Forms(pages, current, asking, page, below, onChoice) { forms = it } }
            } else {
                Forms(pages, current, asking, null, true, onChoice) { forms = it }
            }
        }
    }
}

/** The form for a file that nothing read, which starts again when a person chooses its kind, job or day. */
@Composable
internal fun PaneScope.TypeFilePane(
    pages: PayPages,
    why: WhyPages,
    ref: TypePayRef,
) {
    var choice by remember(ref) { mutableStateOf(FileChoice()) }
    FormPane(pages, why, ref, choice, { choice = it }) {
        listOfNotNull(pages.fromFile(ref.source, choice, ref.folderLink))
    }
}

/** The page of the PDF beside [form], or above it on a small screen, where it can be folded away. */
@Composable
private fun PaneScope.BesidePage(
    why: WhyPages,
    mode: FormMode.Correct,
    onTurn: (Int) -> Unit,
    saysKept: Boolean,
    form: @Composable (page: (LazyListScope.() -> Unit)?, below: Boolean) -> Unit,
) {
    var index by remember(mode) { mutableStateOf(mode.pages.first()) }

    fun turn(to: Int) {
        index = to
        onTurn(to)
    }
    var folded by rememberSaveable { mutableStateOf(false) }
    val count by readCached("why.pdfPages", why, mode.sourceId) { why.pdfPages(mode.sourceId) }
    val name by readCached("why.pdfName", why, mode.sourceId) { why.pdfName(mode.sourceId) }
    val place by readCached("why.pdfPageAt", why, mode.sourceId, index) { why.pdfPageAt(mode.sourceId, index) }
    val kept = (count as? PageRead.Ready)?.value
    // A file that nothing read has pages, though no text of them is kept.
    val unread = if (kept == 0) pdfPageCount(mode.sourceId) { why.pdfBytes(mode.sourceId) } else 0
    val shown =
        (place as? PageRead.Ready)?.value ?: PdfPlace(index.toLong(), "", emptyList()).takeIf { index < unread }
    val picture = drawnPage(mode.sourceId, shown) { why.pdfBytes(mode.sourceId) }
    val pageCount = if (kept == 0) unread else kept ?: 0
    val title = listOf((name as? PageRead.Ready)?.value.orEmpty(), "${index + 1} of $pageCount").filter { it.isNotEmpty() }

    fun LazyListScope.thePage() {
        item("page title") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Words(title.joinToString(" · "), Modifier.weight(1f), Theme.type.name)
                if (index > 0) TextAction(PageAction("Previous") { turn(index - 1) })
                if (index + 1 < pageCount) TextAction(PageAction("Next") { turn(index + 1) })
            }
        }
        if (saysKept && pageCount > 1) item("kept") { Words("What you type is kept as what this page says.") }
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
    onChoice: (FileChoice) -> Unit,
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
                first.fromFile?.let { FileChoices(first, it, today, onChoice) }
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

/** What kind of document a typed file is, and whose. Choosing starts the form again from there. */
@Composable
private fun FileChoices(
    form: PayForm,
    file: FromFile,
    today: LocalDate,
    choose: (FileChoice) -> Unit,
) {
    val day = typedDate(form.date, today)
    val job = file.jobs.firstOrNull { it.subject == form.subject }
    Choices(
        listOf(false, true),
        form.document,
        { choose(FileChoice(it, job?.subject.orEmpty(), day)) },
        { if (it) "P60" else "Payslip" },
    )
    if (file.jobs.isNotEmpty()) {
        val none = "A job that isn't here"
        Picker(
            "Job",
            job?.name ?: none,
            { query ->
                PickerRows(
                    file.jobs
                        .filter { it.name.contains(query.trim(), ignoreCase = true) }
                        .map { found -> PickerRow(found.name) { choose(FileChoice(form.document, found.subject, day)) } },
                    listOf(PickerRow(none) { choose(FileChoice(form.document, "", day)) }),
                )
            },
        )
    }
    if (job != null && !form.document && day != null) {
        TextAction(PageAction("Start from the payslip before this day") { choose(FileChoice(false, job.subject, day)) })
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
            // A typed page only says what the paper says, so the payment meets it by itself.
            if (form.receivedAgrees && form.mode !is FormMode.Correct) {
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
            val removes = "Remove ${line.description.ifEmpty { line.figure.ifEmpty { "this line" } }}"
            TextAction(
                PageAction("×") { change(form.copy(lines = form.lines.filter { it.id != line.id })) },
                Modifier.semantics { contentDescription = removes },
            )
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
