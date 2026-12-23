package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.MissingPayslip
import com.moneymanager.core.engine.checkAllTotals
import com.moneymanager.core.engine.missingPayslips
import com.moneymanager.core.engine.unexplainedPay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs

/** How many days from a pay day a payment can still be the net pay. */
private const val PAYMENT_DAYS = 5

private const val DAYS_PER_WEEK = 7

/** The Pay place. Nothing is stored for it: it is a view of transactions and stated totals, found by their figures. */
class PayQueries(
    private val database: MoneyManagerDatabase,
) {
    private suspend fun checks(): PayChecks = PayChecks(database.missingPayslips(), database.unexplainedPay(), database.checkAllTotals())

    /** Every job with its years, payslips, documents and problems, and the pensions. */
    suspend fun overview(today: LocalDate): PayOverview =
        database.transactionWithResult {
            val data = database.loadPay()
            PayOverview(
                data.jobs(checks(), today),
                pensionSummaries(data),
                data.unusable.sortedByDescending { it.date },
            )
        }

    /** The first day of the tax year of each payslip, by its record. */
    suspend fun yearStarts(): Map<Long, LocalDate> =
        database.payPagesQueries
            .payRecords()
            .awaitAsList()
            .mapNotNull { record -> record.year_start?.let { record.id to LocalDate.parse(it) } }
            .toMap()

    /** Null if the transaction isn't a payslip. */
    suspend fun payslip(
        transaction: Long,
        today: LocalDate,
    ): PayslipDetail? =
        database.transactionWithResult {
            val data = database.loadPay()
            val payslip = data.payslips.firstOrNull { it.transaction == transaction } ?: return@transactionWithResult null
            // Money that no payslip explains is every amount of the ledger to read, and only says something about a
            // payslip whose own net pay hasn't arrived.
            val unexplained =
                if (payslip.netPay == NetPay.NotArrived) database.unexplainedPay(nearPayDay(payslip.date)) else emptyList()
            val checks = PayChecks(database.missingPayslips(), unexplained, database.checkAllTotals())
            val job = data.job(payslip.subject, checks, today)
            val row =
                job.years
                    .flatMap { it.rows }
                    .filterIsInstance<PayRow.Payslip>()
                    .first { it.payslip.record == payslip.record }
            val year = data.payslipsOf(payslip.subject, data.yearStartOf(payslip))
            val before =
                checks.missing
                    .filter { it.subject == payslip.subject && it.payDay < payslip.date }
                    .maxByOrNull { it.payDay }
                    ?.takeIf { hole -> year.none { it.date > hole.payDay && it.date < payslip.date } }
            PayslipDetail(
                payslip.subject,
                job.employer,
                job.employee,
                payslip.summary(),
                payslip.lines,
                payslip.deductions,
                soFar(payslip, year, checks),
                before,
                row.problems,
                payslip.taxCode,
                source(payslip.record, payslip.sourceId),
            )
        }

    private fun soFar(
        payslip: Payslip,
        year: List<Payslip>,
        checks: PayChecks,
    ): List<SoFar> {
        val totals = checks.totals.of(payslip.subject)
        val figures =
            (payslip.totals.filter { !it.own }.map { it.figure } + payslip.lines.mapNotNull { it.figure })
                .filterNot { it.startsWith(PayFigures.EMPLOYER_PREFIX) && payslip.printed(it) == null }
                .distinct()
                .sortedWith(compareBy({ PayFigures.ORDER.indexOf(it).takeIf { at -> at >= 0 } ?: PayFigures.ORDER.size }, { it }))
        return figures.map { figure ->
            val adds = payslip.adds(figure)
            val point =
                totals
                    .filter { it.figure == figure }
                    .flatMap { it.points }
                    .firstOrNull { it.record == payslip.record && !it.document && it.from != it.to }
            val expected = point?.ours ?: year.filter { it.date <= payslip.date }.addUp { it.adds(figure) }
            SoFar(figure, expected - adds, adds, expected, payslip.printed(figure), point?.missing)
        }
    }

    private suspend fun source(
        record: Long,
        sourceId: Long,
    ): PaySource {
        val pages =
            database.payPagesQueries
                .payRecordPages(record)
                .awaitAsList()
                .map { it.toInt() }
        val typed =
            database.payPagesQueries
                .payPdfLines(sourceId)
                .awaitAsList()
                .any { it.method == "TYPED" && it.page.toInt() in pages }
        val name =
            database.payPagesQueries
                .paySourceName(sourceId)
                .awaitAsOneOrNull()
                ?.name
                .orEmpty()
        return PaySource(sourceId, name, pages, typed)
    }

    /** One year of one job: its figures as each document gives them, and month by month. */
    suspend fun year(
        subject: String,
        start: LocalDate,
        today: LocalDate,
    ): PayYearDetail? =
        database.transactionWithResult {
            val data = database.loadPay()
            val payslips = data.payslipsOf(subject, start)
            val document = data.documentOf(subject, start)
            if (payslips.isEmpty() && document == null) return@transactionWithResult null
            val [employer, employee] = jobParts(subject)
            val missing = database.missingPayslips().filter { it.subject == subject && it.yearStart == start }
            val checks = database.checkAllTotals().of(subject)
            PayYearDetail(
                subject,
                employer,
                employee,
                start,
                yearEnd(start),
                today <= yearEnd(start),
                payslips.firstOrNull()?.asset ?: checkNotNull(document).totals.first().asset,
                payslips.size,
                document?.name ?: data.documents.firstOrNull { it.subject == subject }?.name,
                document?.record,
                document?.taxCode ?: payslips.lastOrNull { it.taxCode != null }?.taxCode,
                yearFigures(payslips, document),
                monthRows(payslips, missing, checks, start),
            )
        }

    /** Every account that pay has gone to as a pension, with what was paid in from any side. */
    suspend fun pensions(): List<PensionSummary> = database.transactionWithResult { pensionSummaries(database.loadPay()) }

    private suspend fun pensionSummaries(data: PayData): List<PensionSummary> =
        pensionAccounts(data).map { account ->
            val id = (account.key as AccountKey.Linked).id
            val paid =
                database.payPagesQueries
                    .payAccountLegs(id)
                    .awaitAsList()
                    .groupBy { it.asset_id to it.asset }
                    .map { [key, legs] ->
                        Amount(data.assetOf(key.first, key.second), legs.addUp { BigDecimal(it.amount) })
                    }
            PensionSummary(account, paid)
        }

    private fun pensionAccounts(data: PayData): List<AccountName> =
        data.payslips
            .asSequence()
            .flatMap { it.lines }
            .filter { it.isPension() && it.account.key is AccountKey.Linked }
            .map { it.account }
            .distinctBy { it.key }
            .sortedBy { it.name.lowercase() }
            .toList()

    private fun PayLine.isPension(): Boolean =
        kind == PayLineKind.GIVEN_UP || figure == PayFigures.PENSION || figure == PayFigures.EMPLOYER_PENSION

    private fun PayData.assetOf(
        id: Long?,
        text: String,
    ) = AssetName(assetKey(id, text), id?.let(symbols::get) ?: text)

    /** What went into a pension, year by year and by which side. Null if no payslip paid into the account. */
    suspend fun pension(
        account: Long,
        today: LocalDate,
    ): PensionDetail? =
        database.transactionWithResult {
            val data = database.loadPay()
            val name = pensionAccounts(data).firstOrNull { it.key == AccountKey.Linked(account) } ?: return@transactionWithResult null
            val day = data.payslips.firstOrNull { it.yearStart != null }?.yearStart ?: LocalDate(2000, 1, 1)
            val legs =
                database.payPagesQueries
                    .payAccountLegs(account)
                    .awaitAsList()
            val slips = data.payslips.associateBy { it.transaction }
            val years =
                legs
                    .groupBy { yearOf(LocalDate.parse(it.event_date), day) to (it.asset_id to it.asset) }
                    .map { [key, inYear] ->
                        val [start, asset] = key
                        val transactions = inYear.map { it.transaction_id }.distinct()
                        val lines =
                            transactions
                                .mapNotNull(slips::get)
                                .flatMap { it.lines }
                                .filter { it.account.key == name.key }

                        fun of(kind: (PayLine) -> Boolean) = lines.filter(kind).addUp { it.amount }
                        val beforeTax = -of { it.kind == PayLineKind.GIVEN_UP }
                        val you = of { it.kind == PayLineKind.DEDUCTION } - of { it.kind == PayLineKind.REFUND }
                        val employer = of { it.kind == PayLineKind.ON_TOP }
                        val total = inYear.addUp { BigDecimal(it.amount) }
                        PensionYear(
                            start,
                            today <= yearEnd(start),
                            data.assetOf(asset.first, asset.second),
                            you,
                            beforeTax,
                            employer,
                            total - you - beforeTax - employer,
                            transactions,
                        )
                    }.sortedByDescending { it.start }
            PensionDetail(name, account, years)
        }

    /** The payments of the net pay's asset within a few days of the pay day, those of the right amount first. */
    suspend fun possiblePayments(transaction: Long): List<PossiblePayment> =
        database.transactionWithResult {
            val data = database.loadPay()
            val payslip = data.payslips.firstOrNull { it.transaction == transaction } ?: return@transactionWithResult emptyList()
            val net = payslip.net ?: return@transactionWithResult emptyList()
            candidates(data, payslip.date)
                .filter { it.amount.asset.key == payslip.asset.key }
                .map { it.copy(right = it.amount.value.compareTo(net) == 0) }
                .sortedWith(compareBy({ !it.right }, { abs(it.date.daysUntil(payslip.date)) }))
        }

    private suspend fun candidates(
        data: PayData,
        day: LocalDate,
    ): List<PossiblePayment> =
        database.payPagesQueries
            .payCandidates(
                day.minus(PAYMENT_DAYS, DateTimeUnit.DAY).toString(),
                day.plus(PAYMENT_DAYS, DateTimeUnit.DAY).toString(),
            ).awaitAsList()
            .map {
                PossiblePayment(
                    it.record_id,
                    it.transaction_id,
                    LocalDate.parse(it.event_date),
                    AccountName(accountKey(it.account_id, it.account), it.account_id?.let(data.names::get) ?: it.account),
                    Amount(data.assetOf(it.asset_id, it.asset), BigDecimal(it.amount)),
                    right = false,
                )
            }

    /**
     * What the form for a payslip of [subject] paid on [date] starts from: the payslip before it that adds up, else the
     * nearest after it, with the period of the one that is missing.
     */
    suspend fun start(
        subject: String,
        date: LocalDate,
    ): PayStart? =
        database.transactionWithResult {
            val data = database.loadPay()
            val job = data.payslips.filter { it.subject == subject }
            if (job.isEmpty()) return@transactionWithResult null
            val from = job.lastOrNull { it.date < date } ?: job.first { it.date >= date }
            val missing =
                database
                    .missingPayslips()
                    .filter { it.subject == subject }
                    .minByOrNull { abs(it.payDay.daysUntil(date)) }
                    ?.takeIf { abs(it.payDay.daysUntil(date)) <= PAYMENT_DAYS }
            startFrom(data, subject, date, from, job, missing)
        }

    private suspend fun startFrom(
        data: PayData,
        subject: String,
        date: LocalDate,
        from: Payslip,
        job: List<Payslip>,
        missing: MissingPayslip?,
    ): PayStart {
        val [employer, employee] = jobParts(subject)
        val yearStart = missing?.yearStart ?: yearOf(date, data.yearStartDay(subject))
        val period = missing?.let(::periodName) ?: shifted(from, date, yearStart)
        val number = period.substringAfter(' ', "").toIntOrNull()
        val lines =
            from.lines.map {
                StartLine(it.kind, it.description, it.amount, it.account, it.figure.orEmpty())
            }
        val printed = job.flatMap { slip -> slip.totals.filter { !it.own } }.distinctBy { it.figure }
        val earlier = job.filter { data.yearStartOf(it) == yearStart && it.date < date }
        val totals =
            printed
                .sortedBy { PayFigures.ORDER.indexOf(it.figure) }
                .map { total ->
                    val added =
                        from.lines
                            .filter { it.figure == total.figure }
                            .addUp { if (it.kind == PayLineKind.REFUND) -it.amount else it.amount }
                    // Only what follows from payslips is offered: a year that we don't have from its start says nothing.
                    val before = earlier.lastOrNull()?.printed(total.figure)
                    val wouldBe = before?.plus(added) ?: added.takeIf { earlier.isEmpty() && yearStart >= date.minusDays(DAYS_PER_WEEK) }
                    StartTotal(total.figure, total.account, wouldBe)
                }
        val net = from.net
        val received =
            candidates(data, date)
                .filter { it.amount.asset.key == from.asset.key }
                .sortedWith(compareBy({ net == null || it.amount.value.compareTo(net) != 0 }, { abs(it.date.daysUntil(date)) }))
                .firstOrNull()
                ?.let { it.copy(right = net != null && it.amount.value.compareTo(net) == 0) }
        return PayStart(
            subject,
            employer,
            employee,
            date,
            number.takeIf { period.startsWith("month") },
            number.takeIf { period.startsWith("week") },
            yearStart,
            from.asset,
            from.date,
            lines,
            totals,
            from.taxCode,
            received,
        )
    }

    /** The file that a payslip or a document was read from, or null for one that has none. */
    suspend fun file(sourceId: Long): PayFile? =
        database.transactionWithResult {
            val file = database.payPagesQueries.paySourceName(sourceId).awaitAsOneOrNull() ?: return@transactionWithResult null
            PayFile(file.name, file.bytes, database.payPagesQueries.paySourceRecords(sourceId).awaitAsOne())
        }

    /** What the document of the year from [start] starts from. */
    suspend fun yearForm(
        subject: String,
        start: LocalDate,
    ): YearStartForm? =
        database.transactionWithResult {
            val data = database.loadPay()
            val payslips = data.payslipsOf(subject, start).sortedBy { it.date }
            if (payslips.isEmpty()) return@transactionWithResult null
            val [employer, employee] = jobParts(subject)
            val figures = yearFigures(payslips, null)
            val accounts =
                payslips
                    .flatMap { slip ->
                        slip.totals.map { it.figure to it.account } +
                            slip.lines.mapNotNull { line -> line.figure?.let { it to line.account } }
                    }.toMap()
            val employerAccount =
                payslips.flatMap { it.lines }.firstOrNull { it.kind == PayLineKind.EARNING }?.account
            PayYearStart(figures, accounts, employerAccount).let { found ->
                YearStartForm(
                    subject,
                    employer,
                    employee,
                    start,
                    yearEnd(start),
                    payslips.last().asset,
                    found.totals(),
                    data.documents
                        .filter { it.subject == subject }
                        .lastOrNull { it.taxCode != null }
                        ?.taxCode
                        ?: payslips.lastOrNull { it.taxCode != null }?.taxCode,
                    data.documents.firstOrNull { it.subject == subject }?.name ?: "P60",
                )
            }
        }

    private class PayYearStart(
        val figures: List<YearFigure>,
        val accounts: Map<String, AccountName>,
        val employer: AccountName?,
    ) {
        fun totals(): List<StartTotal> =
            figures.mapNotNull { figure ->
                val account = (if (PayFigures.leavesEmployer(figure.figure)) employer else accounts[figure.figure]) ?: employer
                account?.let { StartTotal(figure.figure, it, figure.payslips) }
            }
    }

    /** The period of [date], counted on from that of [from]. */
    private fun shifted(
        from: Payslip,
        date: LocalDate,
        yearStart: LocalDate,
    ): String {
        val number = from.period.substringAfter(' ', "").toIntOrNull() ?: return ""
        if (from.period.startsWith("week")) return "week ${yearStart.daysUntil(date) / DAYS_PER_WEEK + 1}"
        val months = (date.year - yearStart.year) * MONTHS_PER_YEAR + (date.month.ordinal - yearStart.month.ordinal)
        return if (from.period.startsWith("month")) "month ${months + 1}" else "month $number"
    }

    private fun LocalDate.minusDays(days: Int): LocalDate = minus(DatePeriod(days = days))
}

private const val MONTHS_PER_YEAR = 12
