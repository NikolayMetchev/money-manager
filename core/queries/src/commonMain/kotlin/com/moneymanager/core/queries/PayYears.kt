package com.moneymanager.core.queries

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.MissingPayslip
import com.moneymanager.core.engine.TotalCheck
import com.moneymanager.core.engine.TotalPoint
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

// The tax years of a job, and whether its documents agree (ui/pay.md, "A year").

/** A pound between a document for a year and the payslips. */
private val UNIT = BigDecimal("1")

private val ONE_YEAR = DatePeriod(years = 1)

/** Only the day and month of a year's start matter. */
private const val ANY_YEAR = 2000

/** The day of the year that a job's years begin on: what its payslips say, else the calendar year. */
internal fun PayData.yearStartDay(subject: String): LocalDate =
    payslips.firstOrNull { it.subject == subject && it.yearStart != null }?.yearStart
        ?: documents.firstOrNull { it.subject == subject }?.yearStart
        ?: LocalDate(ANY_YEAR, 1, 1)

/** The start of the year of [date] for a job whose years begin as [day] does. */
internal fun yearOf(
    date: LocalDate,
    day: LocalDate,
): LocalDate {
    val same = day.plus(DatePeriod(years = date.year - day.year))
    return if (same <= date) same else same.minus(ONE_YEAR)
}

internal fun yearEnd(start: LocalDate): LocalDate = start.plus(ONE_YEAR).minus(1, DateTimeUnit.DAY)

internal fun PayData.yearStartOf(payslip: Payslip): LocalDate = payslip.yearStart ?: yearOf(payslip.date, yearStartDay(payslip.subject))

internal fun PayData.payslipsOf(
    subject: String,
    start: LocalDate,
): List<Payslip> = payslips.filter { it.subject == subject && yearStartOf(it) == start }

internal fun PayData.documentOf(
    subject: String,
    start: LocalDate,
): YearDocument? = documents.firstOrNull { it.subject == subject && it.yearStart == start }

/** The figures of a year as the payslips add them up, as the last of them prints them and as its document states them. */
internal fun yearFigures(
    payslips: List<Payslip>,
    document: YearDocument?,
): List<YearFigure> {
    val inOrder = payslips.sortedBy { it.date }
    val names =
        (
            inOrder.flatMap { slip -> slip.totals.map { it.figure } + slip.lines.flatMap { it.figures } } +
                document?.totals.orEmpty().map { it.figure }
        ).filterNot { it.startsWith(PayFigures.EMPLOYER_PREFIX) }
            .toMutableSet()
    // With a document, pay is compared as what was taxable, which the gross only stands in for.
    if (document?.totals?.any { it.figure == PayFigures.TAXABLE } == true) names -= PayFigures.GROSS
    return names
        .sortedWith(compareBy({ PayFigures.ORDER.indexOf(it).takeIf { at -> at >= 0 } ?: PayFigures.ORDER.size }, { it }))
        .map { figure ->
            val summed =
                when {
                    inOrder.isEmpty() -> null
                    figure == PayFigures.TAXABLE -> taxableOf(inOrder)
                    else -> inOrder.addUp { it.adds(figure) }
                }
            val last = inOrder.lastOrNull()?.printed(figure)
            val stated = document?.totals?.firstOrNull { it.figure == figure }?.amount
            YearFigure(figure, summed, last, stated, agree(summed, stated, last))
        }
}

private fun agree(
    payslips: BigDecimal?,
    document: BigDecimal?,
    last: BigDecimal?,
): Boolean {
    fun near(
        first: BigDecimal?,
        second: BigDecimal?,
    ) = first == null || second == null || (first - second).abs() <= UNIT
    return near(payslips, document) && near(last, document) && near(payslips, last)
}

/** Each payslip's taxable pay: what it says of itself, else what its total so far added, else its gross pay. */
private fun taxableOf(payslips: List<Payslip>): BigDecimal {
    var before: BigDecimal? = BigDecimal.ZERO
    var month = 0
    return payslips.addUp { payslip ->
        // Over a skipped payslip the difference of two totals is more than this one, and would hide what is missing.
        val number = payslip.period.substringAfter(' ', "").toIntOrNull()
        val skipped = payslip.period.startsWith("month") && number != null && month > 0 && number > month + 1
        month = number ?: month
        val own = payslip.totals.firstOrNull { it.own && it.figure == PayFigures.TAXABLE }?.amount
        val soFar = payslip.printed(PayFigures.TAXABLE)
        val previous = before
        val delta = if (soFar != null && previous != null && !skipped) soFar - previous else null
        val added = own ?: delta ?: payslip.gross ?: BigDecimal.ZERO
        before = soFar ?: previous?.let { it + added }
        added
    }
}

/** The checks of one job's figures, with the amounts that leave an employer turned round, as they are shown. */
internal fun List<TotalCheck>.of(subject: String): List<TotalCheck> =
    filter { it.subject == subject }.map { check ->
        if (!PayFigures.leavesEmployer(check.figure)) {
            check
        } else {
            fun TotalPoint.turned() = copy(stated = -stated, ours = -ours)
            check.copy(
                points = check.points.map { it.turned() },
                problems = check.problems.map { it.turned() },
                before = check.before.map { it.turned() },
            )
        }
    }

internal fun TotalPoint.day(): LocalDate = to.toLocalDateTime(TimeZone.UTC).date

private fun TotalPoint.firstDay(): LocalDate = from.toLocalDateTime(TimeZone.UTC).date

/** "month 10" or "week 12", from how long the period is and where it is in its year. */
fun periodName(missing: MissingPayslip): String {
    val days = missing.firstDate.daysUntilDate(missing.lastDate)
    return if (days in WEEKS_AT_LEAST..<MONTH_AT_LEAST) {
        "week ${missing.yearStart.daysUntilDate(missing.firstDate) / DAYS_PER_WEEK + 1}"
    } else {
        val months =
            (missing.firstDate.year - missing.yearStart.year) * MONTHS +
                (missing.firstDate.month.ordinal - missing.yearStart.month.ordinal)
        "month ${months + 1}"
    }
}

private fun LocalDate.daysUntilDate(other: LocalDate): Int = (other.toEpochDays() - toEpochDays()).toInt()

private const val DAYS_PER_WEEK = 7
private const val WEEKS_AT_LEAST = 6
private const val MONTH_AT_LEAST = 27
private const val MONTHS = 12

/** The month by month table: each total as printed, marked where a difference begins or changes. */
internal fun monthRows(
    payslips: List<Payslip>,
    missing: List<MissingPayslip>,
    checks: List<TotalCheck>,
    start: LocalDate,
): List<MonthRow> {
    val inOrder = payslips.sortedBy { it.date }
    val figures = inOrder.flatMap { slip -> slip.totals.filter { !it.own }.map { it.figure } }.distinct()
    val points =
        checks
            .flatMap { check -> check.points.map { check.figure to it } }
            .filter { [_, point] -> point.firstDay() == start && !point.document }
            .groupBy { [figure, point] -> point.record to figure }
    val marked = checks.flatMap { check -> check.problems.map { it.line } }.toSet()
    val before =
        checks
            .flatMap { check -> check.before.filter { it.firstDay() == start }.map { check.figure to it.difference } }
            .toMap()
    val rows =
        inOrder.map { payslip ->
            val cells =
                figures.associateWith { figure ->
                    val point = points[payslip.record to figure]?.firstOrNull()?.second
                    MonthCell(
                        payslip.printed(figure),
                        point?.difference?.takeIf { it.abs() > PENNY },
                        point?.line in marked,
                    )
                }
            payslip.date to (MonthRow.Payslip(payslip.period, payslip.date, payslip.transaction, cells) as MonthRow)
        } +
            missing.map { hole ->
                val earlier = inOrder.lastOrNull { it.date < hole.payDay }
                val later = inOrder.firstOrNull { it.date > hole.payDay }
                val adds =
                    figures
                        .mapNotNull { figure ->
                            val next = later?.printed(figure) ?: return@mapNotNull null
                            val own = later.adds(figure)
                            val last = if (earlier == null) BigDecimal.ZERO else earlier.printed(figure) ?: return@mapNotNull null
                            figure to next - own - last
                        }.toMap()
                hole.payDay to MonthRow.Missing(periodName(hole), hole, adds)
            }
    val sorted = rows.sortedBy { it.first }.map { it.second }
    if (before.isEmpty()) return sorted
    val first = inOrder.firstOrNull()?.period.orEmpty()
    return listOf(MonthRow.Before("Before ${first.ifEmpty { "the first payslip" }}", before)) + sorted
}

private val PENNY = BigDecimal("0.01")
