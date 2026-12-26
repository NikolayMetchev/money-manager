package com.moneymanager.pages.pay

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.MissingPayslip
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.typedRecordId
import com.moneymanager.core.imports.Change
import com.moneymanager.core.imports.pdfText
import com.moneymanager.core.imports.previewOnCopy
import com.moneymanager.core.imports.typedPages
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.AssetName
import com.moneymanager.core.queries.CheckQueries
import com.moneymanager.core.queries.DetailQueries
import com.moneymanager.core.queries.NetPay
import com.moneymanager.core.queries.PayAt
import com.moneymanager.core.queries.PayFigures
import com.moneymanager.core.queries.PayFile
import com.moneymanager.core.queries.PayJob
import com.moneymanager.core.queries.PayLineKind
import com.moneymanager.core.queries.PayOfAccount
import com.moneymanager.core.queries.PayQueries
import com.moneymanager.core.queries.PayRow
import com.moneymanager.core.queries.PayslipDetail
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.readFile
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.Preview
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.minus
import kotlinx.datetime.plus

private const val FIRST_TAX_DAY = 6

/** Who the tax is paid to, as the built-in strategies name it. */
private const val TAX_OFFICE = "HMRC"

/** The pages of Pay. They read through `core/queries`, and hand the engine one request for each action. */
class PayPages(
    private val ledger: Ledger,
    private val today: () -> LocalDate,
    private val stamp: () -> ChangeStamp,
) {
    private val database = ledger.database
    private val pay = PayQueries(database)
    private val details = DetailQueries(database)
    private val checks = CheckQueries(database)

    suspend fun list(people: Set<Long>): PayList = payList(pay.overview(today()), people)

    suspend fun payslip(transaction: Long): PayslipPage? {
        val detail = pay.payslip(transaction, today()) ?: return null
        val possible = if (detail.summary.netPay is NetPay.Arrived) emptyList() else pay.possiblePayments(transaction)
        val typed = details.transaction(transaction)?.typed.orEmpty()
        val correctable = correctableFile(detail.source.sourceId, detail.source.name, detail.source.pages) != null
        return payslipPage(detail, possible, correctable, typed.any { it.record == detail.summary.record })
    }

    /** Whether a transaction is a payslip or the document of a year, and where its page here is. */
    suspend fun pageOf(transaction: Long): PageRef? =
        when (val found = pay.at(transaction)) {
            null -> null
            PayAt.Payslip -> PayslipRef(transaction)
            is PayAt.Document -> PayYearRef(found.subject, found.yearStart)
        }

    /** Where [account] is in Pay: what went into a pension, or the newest year of the job that it employs. */
    suspend fun pageOfAccount(account: Long): PageRef? =
        when (val found = pay.ofAccount(account)) {
            null -> null
            PayOfAccount.Pension -> PensionRef(account)
            is PayOfAccount.Employer -> PayYearRef(found.subject, found.yearStart)
        }

    /** The file whose pages can be typed: a PDF that is kept. */
    private suspend fun correctableFile(
        sourceId: Long,
        name: String,
        pages: List<Int>,
    ): PayFile? {
        if (pages.isEmpty() || !name.endsWith(".pdf", ignoreCase = true)) return null
        // A file with nothing in it is what its typed page says, so typing it again would be another file.
        return pay.file(sourceId)?.takeIf { it.bytes.isNotEmpty() }
    }

    suspend fun missing(
        subject: String,
        payDay: LocalDate,
    ): MissingPage? = absent(subject) { it is PayRow.Missing && it.missing.payDay == payDay }

    suspend fun paidWithout(
        subject: String,
        transaction: Long,
    ): MissingPage? = absent(subject) { it is PayRow.Unexplained && it.payment.transaction == transaction }

    private suspend fun absent(
        subject: String,
        row: (PayRow) -> Boolean,
    ): MissingPage? {
        val job = pay.overview(today()).jobs.firstOrNull { it.subject == subject } ?: return null
        val found = job.years.flatMap { it.rows }.firstOrNull(row) ?: return null
        return missingPage(job.employer, job.employee, subject, found)
    }

    suspend fun year(
        subject: String,
        start: LocalDate,
    ): YearPage? {
        val detail = pay.year(subject, start, today()) ?: return null
        val document = pay.document(subject, start)
        val typed = document?.let { typedKey(it.record) }
        val file = document?.let { pay.file(it.sourceId) }
        val pdf = document?.let { found -> file?.let { correctableFile(found.sourceId, it.name, found.pages) } }
        val onPage =
            document != null && pdf != null && typed == null &&
                database.typedPages(document.sourceId).keys.any { it in document.pages }
        return yearPage(detail, typed != null || pdf != null, onPage)
    }

    suspend fun pension(account: Long): PensionPage? {
        val detail = pay.pension(account, today()) ?: return null
        val worth =
            checks.worth(account).map { found ->
                val newest = found.newest
                "Worth ${figure(newest.worth, found.asset, 2, Signs.BALANCE)}"
            }
        return pensionPage(detail, worth)
    }

    /** The form for a payslip that isn't here, paid on [date]. Without one to copy, it starts empty. */
    suspend fun fillPayslip(
        subject: String,
        date: LocalDate,
    ): PayForm? {
        val start = pay.start(subject, date) ?: return blankPayslip(subject, date)
        val missing =
            pay
                .overview(today())
                .jobs
                .firstOrNull { it.subject == subject }
                ?.years
                ?.flatMap { it.rows }
                ?.filterIsInstance<PayRow.Missing>()
                ?.firstOrNull { it.missing.payDay == date }
                ?.missing
        val accounts = (start.lines.map { it.account } + start.totals.map { it.account }).distinctBy { it.key }
        return PayForm(
            mode = FormMode.Fill,
            document = false,
            title = "Fill in a payslip",
            subject = subject,
            employer = start.employer,
            employee = start.employee,
            from = start.from?.let { "Started from ${dateText(it)}" }.orEmpty(),
            date = dateText(date),
            period = (start.week ?: start.month)?.toString().orEmpty(),
            weekly = start.week != null,
            yearStart = start.yearStart,
            asset = start.asset,
            lines =
                start.lines.mapIndexed { index, line ->
                    FormLine(
                        index,
                        line.kind,
                        line.description,
                        line.account.name,
                        line.figures.firstOrNull().orEmpty(),
                        number(line.amount, start.asset),
                        also = line.figures.getOrNull(1).orEmpty(),
                    )
                },
            totals = start.totals.map { FormTotal(it.figure, it.account.name, "", it.wouldBe) },
            taxCode = start.taxCode.orEmpty(),
            received = start.received,
            takeReceived = start.received?.right == true,
            accounts = accounts,
            missing = missing?.let { it.firstDate to it.lastDate },
        )
    }

    /** The form for a payslip of a job that there is no payslip of. [subject] is empty for a job that isn't here at all. */
    suspend fun blankPayslip(
        subject: String = "",
        date: LocalDate? = null,
    ): PayForm {
        val blank = pay.blank()
        val asset = blank.asset ?: AssetName(AssetKey.Named(""), "")
        return PayForm(
            mode = FormMode.Fill,
            document = false,
            title = "Fill in a payslip",
            subject = subject,
            employer = subject.substringBeforeLast(" #"),
            employee = subject.substringAfterLast(" #", ""),
            from = "",
            date = date?.let { dateText(it) }.orEmpty(),
            period = "",
            weekly = false,
            yearStart = date ?: today(),
            asset = asset,
            lines = emptyList(),
            totals = emptyList(),
            taxCode = "",
            received = null,
            takeReceived = false,
            accounts = blank.accounts,
            job = NewJob("6 April", blank.assets),
        )
    }

    /** The form for the document of a year that isn't here. */
    suspend fun fillYear(
        subject: String,
        start: LocalDate,
    ): PayForm? {
        val found = pay.yearForm(subject, start) ?: return null
        return PayForm(
            mode = FormMode.Fill,
            document = true,
            title = found.name,
            subject = subject,
            employer = found.employer,
            employee = found.employee,
            from = "Started from the sum of the payslips",
            date = dateText(found.yearEnd),
            period = "",
            weekly = false,
            yearStart = found.yearStart,
            asset = found.asset,
            lines = emptyList(),
            totals = found.totals.map { FormTotal(it.figure, it.account.name, "", it.wouldBe) },
            taxCode = found.taxCode.orEmpty(),
            received = null,
            takeReceived = false,
            accounts = found.totals.map { it.account }.distinctBy { it.key },
        )
    }

    /**
     * The form that types the file [sourceId], which nothing read, as a payslip or a P60 of one of its pages. It starts from
     * what can be made out of the file's text, and the rest from the job's payslips. Null if it isn't a PDF that is kept.
     */
    suspend fun fromFile(
        sourceId: Long,
        choice: FileChoice = FileChoice(),
    ): PayForm? {
        val file =
            pay.file(sourceId)?.takeIf { it.bytes.isNotEmpty() && it.name.endsWith(".pdf", ignoreCase = true) } ?: return null
        val text = withContext(ioDispatcher) { database.pdfText(sourceId, file.name, file.bytes) }
        val jobs = pay.overview(today()).jobs
        val hints = documentHints(text.flatten(), jobs.map { it.subject })
        val job = jobs.firstOrNull { it.subject == (choice.job ?: hints.job) }
        val form =
            if (choice.document ?: (hints.kind == DocumentKind.P60)) {
                yearFromFile(job, hints.taxYear, choice.date ?: hints.payDay)
            } else {
                payslipFromFile(job, choice.date ?: hints.payDay)
            }
        val page = text.indexOfFirst { documentKind(it) != null }.coerceAtLeast(0)
        return form.copy(
            mode = FormMode.Correct(sourceId, listOf(page)),
            title = if (form.document) "Type this ${form.title}" else "Type this payslip",
            takeReceived = false,
            fromFile = FromFile(file.name, jobs.map { JobName(it.subject, jobName(it.employer, it.employee)) }),
        )
    }

    /** The payslip of [job] before [day], with what wasn't made out left empty. Without a job it is empty altogether. */
    private suspend fun payslipFromFile(
        job: PayJob?,
        day: LocalDate?,
    ): PayForm {
        val start = job?.let { fillPayslip(it.subject, day ?: today()) } ?: blankPayslip(job?.subject.orEmpty(), day)
        return if (day == null) start.copy(date = "", period = "", missing = null) else start
    }

    /** The document of a year, named by [PayForm.title], started from the sum of the payslips of [job] if it has any. */
    private suspend fun yearFromFile(
        job: PayJob?,
        taxYear: Int?,
        day: LocalDate?,
    ): PayForm {
        val starts = job?.years?.firstOrNull()?.start ?: LocalDate(today().year, Month.APRIL, FIRST_TAX_DAY)
        val year =
            when {
                taxYear != null -> LocalDate(taxYear, starts.month, starts.day)

                day != null -> yearOfDay(day, starts)

                // A document is of a year that has ended.
                else -> yearOfDay(today().minus(1, DateTimeUnit.YEAR), starts)
            }
        val found = job?.let { fillYear(it.subject, year) }
        if (found != null) return found
        val blank = pay.blank()
        val subject = job?.subject.orEmpty()
        return PayForm(
            mode = FormMode.Fill,
            document = true,
            title = "P60",
            subject = subject,
            employer = subject.substringBeforeLast(" #"),
            employee = subject.substringAfterLast(" #", ""),
            from = "",
            date = dateText(year.plus(1, DateTimeUnit.YEAR).minus(1, DateTimeUnit.DAY)),
            period = "",
            weekly = false,
            yearStart = year,
            asset = blank.asset ?: AssetName(AssetKey.Named(""), ""),
            lines = emptyList(),
            totals =
                listOf(
                    FormTotal(PayFigures.TAXABLE, "", ""),
                    FormTotal("Income tax", TAX_OFFICE, ""),
                    FormTotal("National Insurance", TAX_OFFICE, ""),
                ),
            taxCode = "",
            received = null,
            takeReceived = false,
            accounts = blank.accounts,
            job = NewJob("${starts.day} ${starts.month.name.lowercase().replaceFirstChar(Char::uppercase)}", blank.assets),
        )
    }

    /**
     * The forms that start from what a payslip says now: they change what was typed, or type the page of a file that was
     * misread. A page is typed whole, so there is one form for each payslip on it. Empty if neither can be done.
     */
    suspend fun correct(transaction: Long): List<PayForm> {
        val detail = pay.payslip(transaction, today()) ?: return emptyList()
        val typed = typedKey(detail.summary.record)
        if (typed != null) return listOf(payslipForm(detail, FormMode.Change(typed)))
        val source = detail.source
        correctableFile(source.sourceId, source.name, source.pages) ?: return emptyList()
        return pageForms(source.sourceId, source.pages)
    }

    /** The forms for the pages that the document of a year is on, or for what was typed of it. */
    suspend fun correctYear(
        subject: String,
        start: LocalDate,
    ): List<PayForm> {
        val found = pay.document(subject, start) ?: return emptyList()
        val typed = typedKey(found.record)
        if (typed != null) return listOfNotNull(documentForm(subject, start, FormMode.Change(typed)))
        val source = pay.file(found.sourceId) ?: return emptyList()
        correctableFile(found.sourceId, source.name, found.pages) ?: return emptyList()
        return pageForms(found.sourceId, found.pages)
    }

    /** The source of [record], if a person typed it. */
    private suspend fun typedKey(record: Long): SourceKey? =
        database.payPagesQueries
            .payTypedSource(record)
            .awaitAsOneOrNull()
            ?.let(::SourceKey)

    private suspend fun pageForms(
        sourceId: Long,
        pages: List<Int>,
    ): List<PayForm> {
        val mode = FormMode.Correct(sourceId, pages)
        val found = pay.onPages(sourceId, pages.toSet())
        val payslips =
            found.payslips.mapNotNull { transaction ->
                pay.payslip(transaction, today())?.let { payslipForm(it, mode) }
            }
        return payslips + found.documents.mapNotNull { documentForm(it.subject, it.yearStart, mode) }
    }

    private suspend fun payslipForm(
        detail: PayslipDetail,
        mode: FormMode,
    ): PayForm {
        val summary = detail.summary
        val period = summary.period
        val job = pay.start(detail.subject, summary.date)
        val accounts = (detail.lines.map { it.account } + job?.totals.orEmpty().map { it.account }).distinctBy { it.key }
        val employerAccount = detail.lines.firstOrNull { it.kind == PayLineKind.EARNING }?.account
        return PayForm(
            mode = mode,
            document = false,
            title = "Correct this payslip",
            subject = detail.subject,
            employer = detail.employer,
            employee = detail.employee,
            from = "",
            date = dateText(summary.date),
            period = period.substringAfter(' ', ""),
            weekly = period.startsWith("week"),
            yearStart = job?.yearStart ?: summary.date,
            asset = summary.asset,
            lines =
                detail.lines.mapIndexed { index, line ->
                    val amount = number(line.amount, summary.asset)
                    val also = line.figures.getOrNull(1).orEmpty()
                    FormLine(index, line.kind, line.description, line.account.name, line.figure.orEmpty(), amount, amount, also)
                },
            totals =
                detail.soFar.mapNotNull { total ->
                    val account =
                        job?.totals?.firstOrNull { it.figure == total.figure }?.account
                            ?: employerAccount
                            ?: return@mapNotNull null
                    val printed = total.printed?.let { number(it, summary.asset) }.orEmpty()
                    FormTotal(total.figure, account.name, printed, total.expected, printed)
                },
            taxCode = detail.taxCode.orEmpty(),
            received = null,
            takeReceived = false,
            accounts = accounts,
        )
    }

    private suspend fun documentForm(
        subject: String,
        start: LocalDate,
        mode: FormMode,
    ): PayForm? {
        val found = pay.document(subject, start) ?: return null
        val sums = pay.yearForm(subject, start)?.totals.orEmpty()
        val figures = (found.printed.keys + sums.map { it.figure }).distinct()
        val totals =
            figures.mapNotNull { figure ->
                val sum = sums.firstOrNull { it.figure == figure }
                val account = found.accounts[figure] ?: sum?.account ?: return@mapNotNull null
                val printed = found.printed[figure]?.let { number(it, found.asset) }.orEmpty()
                FormTotal(figure, account.name, printed, sum?.wouldBe, printed)
            }
        val employer = subject.substringBeforeLast(" #")
        return PayForm(
            mode = mode,
            document = true,
            title = "Correct this ${found.name}",
            subject = subject,
            employer = employer,
            employee = subject.substringAfterLast(" #", ""),
            from = "",
            date = dateText(found.yearEnd),
            period = "",
            weekly = false,
            yearStart = start,
            asset = found.asset,
            lines = emptyList(),
            totals = totals,
            taxCode = found.taxCode.orEmpty(),
            received = null,
            takeReceived = false,
            accounts = found.accounts.values.distinctBy { it.key },
        )
    }

    suspend fun save(form: PayForm): Outcome = save(listOf(form))

    /** Saves the forms as one change, or says what it would do first. Several are those of one page. */
    suspend fun save(forms: List<PayForm>): Outcome {
        val day = today()
        forms.firstNotNullOfOrNull { it.problem(day).ifEmpty { null } }?.let { return Outcome.Refused(it) }
        val first = forms.first()
        return when (val mode = first.mode) {
            is FormMode.Correct -> {
                val typed =
                    buildMap {
                        put(mode.pages.first(), forms.flatMap { it.named(day).typedPage(day) })
                        // What ran over more pages is all on the first now.
                        for (page in mode.pages.drop(1)) put(page, emptyList())
                    }
                readPage(mode.sourceId, first.title) { it + typed }
            }

            FormMode.Fill, is FormMode.Change -> {
                val form = first.named(day)
                val record = form.typedRecord(day)
                val net =
                    form.received
                        ?.takeIf { form.takeReceived && form.receivedAgrees }
                        ?.let { RequestDecision.SameEvent(typedRecordId(0), it.record, true) }
                preview(form.title, ImportRequest(typed = listOf(record), decisions = listOfNotNull(net), time = stamp()))
            }
        }
    }

    /** Reads the file of a payslip again, without what was typed of its pages. */
    suspend fun readAsPdfSays(transaction: Long): Outcome {
        val detail = pay.payslip(transaction, today()) ?: return Outcome.Refused("It isn't a payslip any more")
        return readAsSaid(detail.source.sourceId, detail.source.pages)
    }

    /** The same, of the document of a year. */
    suspend fun readYearAsPdfSays(
        subject: String,
        start: LocalDate,
    ): Outcome {
        val found = pay.document(subject, start) ?: return Outcome.Refused("There is no document any more")
        return readAsSaid(found.sourceId, found.pages)
    }

    private suspend fun readAsSaid(
        sourceId: Long,
        pages: List<Int>,
    ): Outcome =
        readPage(sourceId, "Go back to what the PDF says") { typed ->
            // The pages after it that were blanked were part of it.
            val blanked = generateSequence(pages.last() + 1) { it + 1 }.takeWhile { typed[it]?.isEmpty() == true }
            typed - pages.toSet() - blanked.toSet()
        }

    private suspend fun readPage(
        sourceId: Long,
        title: String,
        change: (Map<Int, List<String>>) -> Map<Int, List<String>>,
    ): Outcome =
        withContext(ioDispatcher) {
            val file = pay.file(sourceId) ?: return@withContext Outcome.Refused("There is no file to read again")
            val now = stamp()
            val typed = change(database.typedPages(sourceId))
            when (val reading = readFile(SourceFile(file.name, file.bytes, typed = typed), now.time)) {
                is FileReading.Read -> {
                    preview(title, ImportRequest(files = listOf(reading.file), time = now))
                }

                is FileReading.CannotRead -> {
                    Outcome.Refused(reading.reason)
                }

                is FileReading.NotRecognised -> {
                    Outcome.Refused("Nothing can read ${file.name} without what was typed. Remove the file to take it out.")
                }

                is FileReading.Several -> {
                    Outcome.Refused("More than one strategy fits ${file.name}")
                }
            }
        }

    /** There was no payslip for the period of [missing], as after unpaid leave. */
    suspend fun noPayslip(missing: MissingPayslip): Outcome =
        preview(
            "There was none",
            ImportRequest(
                decisions = listOf(RequestDecision.NoPayslip(missing.after, missing.firstDate, missing.lastDate)),
                time = stamp(),
            ),
        )

    /** Says that a payment is, or isn't, the net pay of a payslip. */
    suspend fun netPay(
        payslip: Long,
        payment: Long,
        same: Boolean,
    ): Outcome =
        preview(
            if (same) "This is the net pay" else "It isn't the net pay",
            ImportRequest(decisions = listOf(RequestDecision.SameEvent(payslip, payment, same)), time = stamp()),
        )

    // Working out what changes can take seconds, so it is never done on the thread that draws.
    private suspend fun preview(
        title: String,
        request: ImportRequest,
    ): Outcome =
        withContext(ioDispatcher) {
            val preview: Change =
                try {
                    ledger.previewOnCopy(request)
                } catch (refused: IllegalArgumentException) {
                    return@withContext Outcome.Refused(refused.message.orEmpty())
                }
            when (preview.report.status) {
                RequestStatus.SAVED -> {
                    Outcome.Saved
                }

                RequestStatus.READY -> {
                    Outcome.Ask(
                        Preview(title, consequences(preview.report)) {
                            val report = withContext(ioDispatcher) { preview.confirm() }
                            if (report.status == RequestStatus.SAVED) null else refusal(report)
                        },
                    )
                }

                else -> {
                    Outcome.Refused(refusal(preview.report))
                }
            }
        }

    private fun refusal(report: ImportReport): String = report.problems.firstOrNull() ?: "Something was saved meanwhile. Try again."

    private fun consequences(report: ImportReport): List<String> {
        fun payments(
            number: Int,
            what: String,
        ) = if (number == 0) null else "$number ${if (number == 1) "payment" else "payments"} $what"
        return listOfNotNull(
            payments(report.transactionsMade.size, "will be added"),
            payments(report.transactionsChanged.size, "will change"),
            payments(report.transactionsRemoved.size, "will go"),
        ).ifEmpty { listOf("Nothing else changes") }
    }
}
