package com.moneymanager.pages.pay

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.ImportPreview
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.MissingPayslip
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.engine.typedRecordId
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.CheckQueries
import com.moneymanager.core.queries.DetailQueries
import com.moneymanager.core.queries.NetPay
import com.moneymanager.core.queries.PayFile
import com.moneymanager.core.queries.PayLineKind
import com.moneymanager.core.queries.PayQueries
import com.moneymanager.core.queries.PayRow
import com.moneymanager.core.queries.PayslipDetail
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.readFile
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.Preview
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** The pages of Pay. They read through `core/queries`, and hand the engine one request for each action. */
class PayPages(
    private val database: MoneyManagerDatabase,
    private val today: () -> LocalDate,
    private val stamp: () -> ChangeStamp,
) {
    private val pay = PayQueries(database)
    private val details = DetailQueries(database)
    private val checks = CheckQueries(database)

    suspend fun list(people: Set<Long>): PayList = payList(pay.overview(today()), people)

    suspend fun payslip(transaction: Long): PayslipPage? {
        val detail = pay.payslip(transaction, today()) ?: return null
        val possible = if (detail.summary.netPay is NetPay.Arrived) emptyList() else pay.possiblePayments(transaction)
        val typed = details.transaction(transaction)?.typed.orEmpty()
        return payslipPage(detail, possible, correctable(detail) != null, typed.any { it.record == detail.summary.record })
    }

    /** The file of a payslip whose page can be typed: a PDF that gave this record alone, from one page. */
    private suspend fun correctable(detail: PayslipDetail): PayFile? {
        if (detail.source.pages.size != 1 || !detail.source.name.endsWith(".pdf", ignoreCase = true)) return null
        // A file with nothing in it is what its typed page says, so typing it again would be another file.
        return pay.file(detail.source.sourceId)?.takeIf { it.records == 1L && it.bytes.isNotEmpty() }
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
    ): YearPage? = pay.year(subject, start, today())?.let(::yearPage)

    suspend fun pension(account: Long): PensionPage? {
        val detail = pay.pension(account, today()) ?: return null
        val worth =
            checks.worth(account).map { found ->
                val newest = found.newest
                "Worth ${figure(newest.worth, found.asset, 2, Signs.BALANCE)}"
            }
        return pensionPage(detail, worth)
    }

    /** The form for a payslip that isn't here, paid on [date]. */
    suspend fun fillPayslip(
        subject: String,
        date: LocalDate,
    ): PayForm? {
        val start = pay.start(subject, date) ?: return null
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
     * The form that starts from what a payslip says now: it changes what was typed, or types the page of a file that was
     * misread. Null if neither can be done.
     */
    suspend fun correct(transaction: Long): PayForm? {
        val detail = pay.payslip(transaction, today()) ?: return null
        val typed =
            details
                .transaction(transaction)
                ?.typed
                .orEmpty()
                .firstOrNull { it.record == detail.summary.record }
        val mode =
            when {
                typed?.content?.key != null -> {
                    FormMode.Change(checkNotNull(typed.content.key))
                }

                correctable(detail) != null -> {
                    FormMode.Correct(detail.source.sourceId, detail.source.pages.single())
                }

                else -> {
                    return null
                }
            }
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

    /** Saves the form as one change, or says what it would do first. */
    suspend fun save(form: PayForm): Outcome {
        val problem = form.problem(today())
        if (problem.isNotEmpty()) return Outcome.Refused(problem)
        return when (val mode = form.mode) {
            is FormMode.Correct -> {
                readPage(mode.sourceId, mapOf(mode.page to form.typedPage(today())), "Correct this payslip")
            }

            FormMode.Fill, is FormMode.Change -> {
                val record = form.typedRecord(today())
                val net =
                    form.received
                        ?.takeIf { form.takeReceived && form.receivedAgrees }
                        ?.let { RequestDecision.SameEvent(typedRecordId(0), it.record, true) }
                preview(form.title, ImportRequest(typed = listOf(record), decisions = listOfNotNull(net), time = stamp()))
            }
        }
    }

    /** Reads the file of a payslip again, without what was typed of its page. */
    suspend fun readAsPdfSays(transaction: Long): Outcome {
        val detail = pay.payslip(transaction, today()) ?: return Outcome.Refused("It isn't a payslip any more")
        return readPage(detail.source.sourceId, emptyMap(), "Go back to what the PDF says")
    }

    private suspend fun readPage(
        sourceId: Long,
        typed: Map<Int, List<String>>,
        title: String,
    ): Outcome =
        withContext(ioDispatcher) {
            val file = pay.file(sourceId) ?: return@withContext Outcome.Refused("There is no file to read again")
            val now = stamp()
            when (val reading = readFile(SourceFile(file.name, file.bytes, typed = typed), now.time)) {
                is FileReading.Read -> preview(title, ImportRequest(files = listOf(reading.file), time = now))
                is FileReading.CannotRead -> Outcome.Refused(reading.reason)
                is FileReading.NotRecognised -> Outcome.Refused("Nothing can read ${file.name}")
                is FileReading.Several -> Outcome.Refused("More than one strategy fits ${file.name}")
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
            val preview: ImportPreview =
                try {
                    database.previewRequest(request)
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
