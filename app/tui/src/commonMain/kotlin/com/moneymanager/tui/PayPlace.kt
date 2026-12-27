package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.core.TypePayRef
import com.moneymanager.presenter.core.filteredPeople
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.pay.CorrectPayslipRef
import com.moneymanager.presenter.pay.CorrectYearRef
import com.moneymanager.presenter.pay.FileChoice
import com.moneymanager.presenter.pay.FillPayslipRef
import com.moneymanager.presenter.pay.FillYearRef
import com.moneymanager.presenter.pay.FormLine
import com.moneymanager.presenter.pay.FormMode
import com.moneymanager.presenter.pay.MissingPage
import com.moneymanager.presenter.pay.MissingPayRef
import com.moneymanager.presenter.pay.NewPayslipRef
import com.moneymanager.presenter.pay.PaidWithoutRef
import com.moneymanager.presenter.pay.PayFix
import com.moneymanager.presenter.pay.PayForm
import com.moneymanager.presenter.pay.PayLineRow
import com.moneymanager.presenter.pay.PayYearRef
import com.moneymanager.presenter.pay.PayslipPage
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.pay.PensionRef
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.query.PayFigures
import com.moneymanager.query.PayLineKind

internal val PAY_KEYS =
    listOf(
        KeyBinding("Enter", "Open the line, or unfold it"),
        KeyBinding("p", "Filter by person"),
    )

internal class PayState {
    var unfolded by mutableStateOf(emptySet<String>())
    val forms = mutableMapOf<PageRef, PayFormState>()

    fun toggle(key: String) {
        unfolded = if (key in unfolded) unfolded - key else unfolded + key
    }
}

/** What was typed into the forms of a page, which stays while the person is elsewhere. */
internal class PayFormState {
    var forms by mutableStateOf<List<PayForm>?>(null)
    var choice by mutableStateOf(FileChoice())
    var page by mutableStateOf<Int?>(null)
    var problem by mutableStateOf("")
}

@Composable
internal fun PayPlace(scope: PlaceScope) {
    val pages = scope.pages
    val state = scope.session.payState
    val chosen = pages.chosenPeople
    val read = read(pages.ledger, chosen) { pages.pay.list(filteredPeople(chosen, pages.people.people())) }
    val list = read.value
    val width = scope.width
    val lines =
        if (list == null) {
            waitingLines(read)
        } else {
            buildList {
                if (list.empty) add(note("No payslips yet. Add the files in Sources, or fill one in."))
                list.jobs.forEach { job ->
                    add(heading(job.title + if (job.problems > 0) " · ${job.problems} to see to" else ""))
                    job.years.forEach { year ->
                        add(
                            Line(
                                columns(year.title, if (year.problems > 0) "${year.problems} to see to" else "", width),
                                key = "year ${year.key}",
                                color = if (year.problems > 0) ALERT else Color.Unspecified,
                                open = { scope.session.open(year.ref) },
                            ),
                        )
                        year.toCheck.forEach { item ->
                            add(payItem(scope, "check ${year.key}", item.date, item.name, item.amount?.number, item.problem, item.ref))
                        }
                        if (year.agreeing.isNotEmpty()) {
                            val open = year.key in state.unfolded
                            add(
                                Line("  ${if (open) "▾" else "▸"} ${year.agreeing.size} agree", key = "agree ${year.key}", open = {
                                    state.toggle(year.key)
                                }),
                            )
                            if (open) {
                                year.agreeing.forEach { item ->
                                    add(payItem(scope, "ok ${year.key}", item.date, item.name, item.amount?.number, "", item.ref))
                                }
                            }
                        }
                    }
                }
                if (list.pensions.isNotEmpty()) add(heading("Pensions"))
                list.pensions.forEach { pension ->
                    add(
                        Line(columns("  ${pension.name}", pension.amounts.joinToString("  "), width), key = pension.ref, open = {
                            scope.session.open(pension.ref)
                        }),
                    )
                }
                if (list.unusable.isNotEmpty()) add(note(list.unusable))
                list.leftOut.forEach { add(note(it)) }
                offer(scope, "Fill a payslip in") { scope.session.open(NewPayslipRef) }
            }
        }
    Page(listOf(heading("Pay")), lines, scope.session.cursor(Place.PAY), width, scope.height) { event ->
        if (event.key == "p") scope.pickPeople()
        event.key == "p"
    }
}

private fun payItem(
    scope: PlaceScope,
    key: String,
    date: String,
    name: String,
    amount: String?,
    problem: String,
    ref: PageRef,
) = Line(
    columns("    $date $name${if (problem.isEmpty()) "" else " · $problem"}", amount.orEmpty(), scope.width),
    key = "$key $ref $date",
    color = if (problem.isEmpty()) Color.Unspecified else ALERT,
    open = { scope.session.open(ref) },
)

@Composable
internal fun PayslipPlace(
    scope: PlaceScope,
    ref: PayslipRef,
) {
    val read = read(scope.pages.ledger, ref) { scope.pages.pay.payslip(ref.transaction) }
    val page = read.value
    val lines = if (page == null) waitingLines(read) else scope.payslipLines(page)
    Page(listOf(heading(page?.title ?: "Payslip")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

private fun PlaceScope.payslipLines(page: PayslipPage): List<Line> =
    buildList {
        val scope = this@payslipLines
        val pay = pages.pay
        page.facts.forEach { add(note(it)) }
        listOf("Gross" to page.gross, "Deductions" to page.deducted, "Net" to page.net).forEach { [name, figure] ->
            add(Line(columns(name, figure?.toString() ?: "–", width)))
        }
        if (page.gross == null) add(note("It gives no gross pay"))
        page.verdicts.forEachIndexed { index, verdict ->
            add(Line(verdict.says, key = "verdict $index", color = if (verdict.standing == Standing.AGREES) Color.Unspecified else ALERT))
            when (verdict.fix) {
                PayFix.NONE -> {}

                PayFix.FILL_MISSING -> {
                    page.missingBefore?.let { offer(scope, "Fill in", "fix $index") { session.open(it) } }
                }

                PayFix.CORRECT -> {
                    offer(scope, "Correct it", "fix $index") { session.open(CorrectPayslipRef(page.transaction)) }
                }

                PayFix.NOT_NET_PAY -> {
                    page.bankRecord?.let { bank ->
                        offer(scope, "It isn't", "fix $index") { act { settle(pay.netPay(page.record, bank, false)) } }
                    }
                }
            }
        }
        if (page.shares.isNotEmpty()) {
            add(heading("Where it went"))
            if (page.sharesSay.isNotEmpty()) add(note(page.sharesSay))
            page.shares.forEach { add(Line(columns("  ${it.name}", it.amount.number, width))) }
        }

        fun payLines(
            title: String,
            rows: List<PayLineRow>,
            total: String?,
            totalName: String,
        ) {
            if (rows.isEmpty()) return
            add(heading(title))
            rows.forEach { row ->
                val about = listOf(row.note, if (title == "Earnings") "" else row.account).filter(String::isNotEmpty)
                add(
                    Line(
                        columns("  ${(listOf(row.name) + about).joinToString(" · ")}", row.amount.number, width),
                        key = "line ${row.line} ${row.name}",
                        open = {
                            session.open(SourcePlaceRef(row.leg, row.line))
                        },
                    ),
                )
            }
            if (total != null) add(Line(columns("  $totalName", total, width)))
        }
        payLines("Earnings", page.earnings, page.gross?.number, "Gross")
        payLines("Deductions", page.deductions, page.deducted?.number, "Deductions")
        payLines("On top of the pay", page.onTop, page.onTopTotal?.number, "Together")
        if (page.soFar.isNotEmpty()) {
            add(heading("So far this year · ${page.soFarSays}"))
            add(note(columns("  Figure", "before  + this  = expected  printed", width)))
            page.soFar.forEach { row ->
                add(
                    Line(
                        columns("  ${row.figure}", "${row.before}  ${row.adds}  ${row.expected}  ${row.printed.ifEmpty { "–" }}", width),
                        key = "so far ${row.figure}",
                        color = if (row.agrees) Color.Unspecified else ALERT,
                    ),
                )
            }
        }
        if (page.net != null) {
            add(heading("Net pay"))
            if (page.bankRecord != null) {
                add(Line(page.received, key = "received", open = { session.open(TransactionRef(page.transaction)) }))
            } else {
                add(note("No bank has it yet"))
                page.possible.forEach { choice ->
                    add(Line(columns("  ${choice.says}", choice.amount.number, width), key = "possible ${choice.record}"))
                    if (choice.right) {
                        offer(scope, "This is the net pay", "net ${choice.record}") {
                            act { settle(pay.netPay(page.record, choice.record, true)) }
                        }
                    } else {
                        add(note("    Its amount isn't the net pay"))
                    }
                }
            }
        }
        add(heading(""))
        add(Line("The payment", key = "payment", open = { session.open(TransactionRef(page.transaction)) }))
        if (page.correctable || page.changeable) {
            offer(scope, "Correct") { session.open(CorrectPayslipRef(page.transaction)) }
        }
        if (page.typed && page.correctable) {
            offer(scope, "Go back to what the PDF says") { act { settle(pay.readAsPdfSays(page.transaction)) } }
        }
    }

@Composable
internal fun PayYearPlace(
    scope: PlaceScope,
    ref: PayYearRef,
) {
    val read = read(scope.pages.ledger, ref) { scope.pages.pay.year(ref.subject, ref.start) }
    val page = read.value
    val width = scope.width
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            buildList {
                page.facts.forEach { add(note(it)) }
                add(Line(page.verdict, color = if (page.standing == Standing.AGREES) Color.Unspecified else ALERT))
                add(heading(columns("Figure", "${page.payslipsHeading}  last payslip  ${page.documentName}", width)))
                page.figures.forEach { row ->
                    add(
                        Line(
                            columns("  ${row.figure} · ${row.says}", "${row.payslips}  ${row.last}  ${row.document}", width),
                            key = "figure ${row.figure}",
                            color = if (row.agrees) Color.Unspecified else ALERT,
                        ),
                    )
                }
                if (page.months.isNotEmpty()) {
                    add(heading("Month by month"))
                    add(note(columns("", page.monthFigures.joinToString("  "), width)))
                    page.months.forEach { month ->
                        val transaction = month.transaction
                        val fill = month.fill
                        add(
                            Line(
                                columns("  ${month.label} ${month.date}", month.cells.joinToString("  ") { it.text }, width),
                                key = "month ${month.label}",
                                color = if (month.cells.any { it.marked }) ALERT else Color.Unspecified,
                                open = transaction?.let { { scope.session.open(PayslipRef(it)) } },
                            ),
                        )
                        if (fill != null) offer(scope, "Fill in", "fill ${month.label}") { scope.session.open(fill) }
                    }
                }
                add(heading(""))
                page.fill?.let { fill -> offer(scope, "Fill in the ${page.documentName}") { scope.session.open(fill) } }
                if (page.payslips == 0) {
                    offer(scope, "Fill in a payslip") { scope.session.open(FillPayslipRef(ref.subject, ref.start)) }
                }
                if (page.correctable) {
                    offer(scope, "Correct the ${page.documentName}") { scope.session.open(CorrectYearRef(ref.subject, ref.start)) }
                }
                if (page.typedOnPage) {
                    offer(scope, "Go back to what the PDF says") {
                        scope.act { scope.settle(scope.pages.pay.readYearAsPdfSays(ref.subject, ref.start)) }
                    }
                }
            }
        }
    Page(listOf(heading(page?.title ?: "A year of pay")), lines, scope.session.cursor(ref), width, scope.height)
}

@Composable
internal fun MissingPayPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val read =
        read(scope.pages.ledger, ref) {
            when (ref) {
                is MissingPayRef -> scope.pages.pay.missing(ref.subject, ref.payDay)
                is PaidWithoutRef -> scope.pages.pay.paidWithout(ref.subject, ref.transaction)
                else -> null
            }
        }
    val page: MissingPage? = read.value
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            buildList {
                page.facts.forEach { add(note(it)) }
                page.says.forEach { add(Line(it)) }
                page.payment?.let { payment ->
                    add(Line(page.paymentSays, key = "payment", open = { scope.session.open(TransactionRef(payment)) }))
                }
                add(Line("Add the file", key = "add", open = { scope.session.goTo(Place.SOURCES) }))
                offer(scope, "Fill it in") { scope.session.open(page.fill) }
                page.missing?.let { missing ->
                    offer(scope, "There was none") {
                        scope.act { scope.settle(scope.pages.pay.noPayslip(missing)) { scope.session.back() } }
                    }
                }
            }
        }
    Page(listOf(heading(page?.title ?: "A missing payslip")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun PensionPlace(
    scope: PlaceScope,
    ref: PensionRef,
) {
    val read = read(scope.pages.ledger, ref) { scope.pages.pay.pension(ref.account) }
    val page = read.value
    val width = scope.width
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            buildList {
                add(Line(columns("Paid in", page.paidIn.joinToString("  "), width)))
                page.worth.forEach { add(Line(it)) }
                add(note(columns("  Year", page.columns.joinToString("  ") + "  together", width)))
                page.years.forEach { add(Line(columns("  ${it.year}", it.amounts.joinToString("  ") + "  ${it.together}", width))) }
                if (page.totals.isNotEmpty()) add(Line(columns("  All", page.totals.joinToString("  "), width)))
                add(Line("Open the account", key = "account", open = { scope.session.open(AccountRef(page.account)) }))
            }
        }
    Page(listOf(heading(page?.title ?: "A pension")), lines, scope.session.cursor(ref), width, scope.height)
}

/** The one form of payslips and of the documents of a year. */
@Composable
internal fun PayFormPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val state =
        scope.session.payState.forms
            .getOrPut(ref) { PayFormState() }
    val pay = scope.pages.pay
    val choice = state.choice
    val read =
        read(scope.pages.ledger, ref, choice) {
            choice to
                when (ref) {
                    is FillPayslipRef -> listOf(pay.fillPayslip(ref.subject, ref.date))
                    NewPayslipRef -> listOf(pay.blankPayslip())
                    is FillYearRef -> listOfNotNull(pay.fillYear(ref.subject, ref.start))
                    is CorrectPayslipRef -> pay.correct(ref.transaction)
                    is CorrectYearRef -> pay.correctYear(ref.subject, ref.start)
                    is TypePayRef -> listOfNotNull(pay.fromFile(ref.source, choice))
                    else -> emptyList()
                }
        }
    val loaded = read.value
    LaunchedEffect(loaded) {
        val wanted = loaded?.takeIf { it.first == state.choice }?.second.orEmpty()
        if (state.forms == null && wanted.isNotEmpty()) state.forms = wanted
    }
    val forms = state.forms
    val mode = forms?.first()?.mode as? FormMode.Correct
    val shownPage = state.page ?: mode?.pages?.firstOrNull()
    val text =
        read(scope.pages.ledger, mode?.sourceId, shownPage) {
            if (mode != null &&
                shownPage != null
            ) {
                scope.pages.why
                    .pdfPageAt(mode.sourceId, shownPage)
                    ?.lines
                    ?.joinToString("\n") { it.text }
            } else {
                null
            }
        }.value
    val lines =
        when {
            loaded != null && loaded.second.isEmpty() -> listOf(note("There is nothing to start it from."))
            forms == null -> waitingLines(read)
            else -> scope.formLines(forms, state, text, ref)
        }
    Page(listOf(heading(forms?.first()?.title ?: "Fill in")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

private fun PlaceScope.formLines(
    forms: List<PayForm>,
    state: PayFormState,
    text: String?,
    ref: PageRef,
): List<Line> =
    buildList {
        val scope = this@formLines
        val today = pages.currentDay()
        val first = forms.first()

        fun change(
            index: Int,
            to: PayForm,
        ) {
            state.forms = state.forms?.mapIndexed { at, was -> if (at == index) to else was }
        }
        val mode = first.mode as? FormMode.Correct
        if (mode != null && text != null) {
            val at = state.page ?: mode.pages.first()
            add(heading("The page of the PDF"))
            text.lines().forEach { add(note("  $it")) }
            if (mode.pages.size > 1) {
                mode.pages.forEach { page ->
                    add(tick("Page ${page + 1}", page == at, key = "page $page") { state.page = page })
                }
            }
        }
        first.fromFile?.let { file ->
            add(
                tick("A document for the year, else a payslip", first.document, key = "document") { document ->
                    state.choice = FileChoice(document, first.subject)
                    state.forms = null
                },
            )
            val none = "A job that isn't here"
            add(
                Line("Job: ${file.jobs.firstOrNull { it.subject == first.subject }?.name ?: none}", key = "job", open = {
                    pickOne("Job", listOf("" to none) + file.jobs.map { it.subject to it.name }, first.subject) {
                        state.choice = FileChoice(first.document, it)
                        state.forms = null
                    }
                }),
            )
        }
        forms.forEachIndexed { index, form ->
            if (forms.size > 1) add(heading("${index + 1} of ${forms.size}: ${form.employer}"))
            val key = "form $index"
            form.job?.let { job ->
                add(field("Employer", form.employer, key = "$key employer") { change(index, form.copy(employer = it)) })
                add(field("Employee number", form.employee, key = "$key employee") { change(index, form.copy(employee = it)) })
                add(
                    field("The year starts", job.yearStarts, key = "$key starts") {
                        change(index, form.copy(job = job.copy(yearStarts = it)))
                    },
                )
                add(
                    choiceField("Paid in", form.asset.symbol, job.assets.map { it to it.symbol }, form.asset, key = "$key asset") {
                        change(index, form.copy(asset = it))
                    },
                )
            }
            add(field("Pay day", form.date, key = "$key date") { change(index, form.copy(date = it)) })
            if (!form.document) {
                add(field(if (form.weekly) "Week" else "Month", form.period, key = "$key period") { change(index, form.copy(period = it)) })
            }
            add(field("Tax code", form.taxCode, key = "$key tax") { change(index, form.copy(taxCode = it)) })
            if (!form.document) {
                section(
                    scope,
                    index,
                    form,
                    "Earnings",
                    listOf(PayLineKind.EARNING, PayLineKind.NOT_PAY, PayLineKind.GIVEN_UP, PayLineKind.REFUND),
                    ::change,
                )
                section(scope, index, form, "Deductions", listOf(PayLineKind.DEDUCTION), ::change)
                section(scope, index, form, "On top of the pay", listOf(PayLineKind.ON_TOP), ::change)
            }
            if (form.totals.isNotEmpty()) {
                add(heading(if (form.document) "For the year, as printed" else "So far this year, as printed"))
                form.totals.forEach { total ->
                    fun put(amount: String) =
                        change(
                            index,
                            form.copy(totals = form.totals.map { if (it.figure == total.figure) it.copy(amount = amount) else it }),
                        )
                    add(field("  ${total.figure}", total.amount, key = "$key total ${total.figure}") { put(it) })
                    val was = total.was
                    if (was != null && was != total.amount) add(note("    Was ${was.ifEmpty { "nothing" }}"))
                }
                if (form.totals.any { it.wouldBe != null && it.amount.isBlank() }) {
                    offer(scope, "Take all that would be", "$key take") { change(index, form.takingWouldBe()) }
                }
            }
            if (!form.document) {
                add(Line("Gross ${form.gross} − ${form.deductions} = net ${form.net} ${form.asset.symbol}"))
                if (form.received != null) {
                    add(Line(form.receivedSays, color = if (form.receivedAgrees) Color.Unspecified else ALERT))
                    if (form.receivedAgrees && form.mode !is FormMode.Correct) {
                        add(
                            tick(
                                "This is the net pay",
                                form.takeReceived,
                                key = "$key net",
                            ) { change(index, form.copy(takeReceived = it)) },
                        )
                    }
                }
            }
        }
        val problem = forms.firstNotNullOfOrNull { form -> form.problem(today).ifEmpty { null } }
        if (problem != null) add(Line(problem, color = Color.Red))
        add(heading(""))
        offer(scope, "Preview and save") {
            if (problem == null) {
                act {
                    settle(pages.pay.save(state.forms.orEmpty())) {
                        session.payState.forms.remove(ref)
                        session.back()
                    }
                }
            }
        }
    }

private fun MutableList<Line>.section(
    scope: PlaceScope,
    index: Int,
    form: PayForm,
    title: String,
    kinds: List<PayLineKind>,
    change: (Int, PayForm) -> Unit,
) {
    add(heading("$title of ${index + 1}".removeSuffix(" of 1")))
    form.lines.filter { it.kind in kinds }.forEach { line ->
        val key = "form $index line ${line.id}"

        fun update(to: FormLine) = change(index, form.copy(lines = form.lines.map { if (it.id == line.id) to else it }))
        add(
            scope.field(
                "  What it is",
                line.description.ifEmpty { line.figure },
                key = "$key what",
            ) { update(line.copy(description = it)) },
        )
        add(scope.field("    Amount", line.amount, key = "$key amount") { update(line.copy(amount = it)) })
        if (line.kind == PayLineKind.DEDUCTION || line.kind == PayLineKind.ON_TOP) {
            add(
                Line("    To: ${line.account}", key = "$key to", open = {
                    scope.pickOrType("To", form.accounts.map { it.name }) { update(line.copy(account = it)) }
                }),
            )
            val figures =
                (form.totals.map { it.figure } + FIGURES)
                    .distinct()
                    .filter { it != "Gross pay" && it != "Taxable pay" && !it.startsWith(PayFigures.GIVEN_UP_PREFIX) }
            add(
                scope.choiceField(
                    "    Counts as",
                    line.figure.ifEmpty { "Nothing" },
                    listOf("" to "Nothing") + figures.map { it to it },
                    line.figure,
                    key = "$key figure",
                ) { update(line.copy(figure = it)) },
            )
        }
        if (line.changed) add(note("    Was ${line.was}"))
        offer(scope, "Take the line away", "$key away") { change(index, form.copy(lines = form.lines.filter { it.id != line.id })) }
    }
    offer(scope, "Another line", "form $index add $title") { change(index, form.withLine(kinds.first())) }
}

private val FIGURES =
    listOf("Income tax", "National Insurance", "Pension", "Student loan", "Employer pension", "Employer National Insurance")
