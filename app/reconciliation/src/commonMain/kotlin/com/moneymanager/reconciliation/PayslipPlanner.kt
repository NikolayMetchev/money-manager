package com.moneymanager.reconciliation

import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.Transfer
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** How often an employment pays: the unit of its `payslip-period` attribute. */
enum class PayPeriodKind(
    val label: String,
) {
    WEEK("Week"),
    MONTH("Month"),
    ;

    companion object {
        fun of(label: String): PayPeriodKind? = entries.firstOrNull { it.label.equals(label, ignoreCase = true) }
    }
}

/** A tax period: [number] [kind]s into the tax year starting on 6 April of [taxYear]. */
data class PayPeriod(
    val taxYear: Int,
    val kind: PayPeriodKind,
    val number: Int,
) {
    override fun toString(): String = "${kind.label} $number"
}

/**
 * One payslip: every transfer one employment's payslip of one pay day booked.
 *
 * [gross] is the gross pay (null when no line says it), [net] the amount paid and [deductions] what went elsewhere.
 * [netMatched] says another record, the bank's, observes the net pay too.
 */
data class Payslip(
    val employment: String,
    val payDate: LocalDate,
    val period: PayPeriod?,
    val lines: List<PayslipTransfer>,
) {
    val gross: Money? get() = lines.firstOrNull { it.line == PayslipLine.GROSS }?.amount
    val earnings: List<PayslipTransfer> get() = lines.filter { it.line == PayslipLine.EARNING }
    val deductions: List<PayslipTransfer> get() = lines.filter { it.line == PayslipLine.DEDUCTION }
    val net: PayslipTransfer? get() = lines.firstOrNull { it.line == PayslipLine.NET }
    val netMatched: Boolean get() = (net?.observationCount ?: 0) > 1

    /**
     * Gross pay less deductions less net pay: zero when the payslip adds up. A deduction coming back into the payroll
     * account (a tax refund) adds to it.
     */
    val imbalance: Money?
        get() {
            val grossLine = lines.firstOrNull { it.line == PayslipLine.GROSS } ?: return null
            val net = net?.amount ?: return null
            val payroll = grossLine.targetAccountId
            return deductions.fold(grossLine.amount - net) { total, line ->
                if (line.targetAccountId == payroll) total + line.amount else total - line.amount
            }
        }
}

/**
 * A payslip an employment should have between two it has: a tax period skipped in the steps its neighbours take.
 * [expectedDate] is its pay day counted on from [previous]'s, the payslip a person fills it in from.
 */
data class MissingPayslip(
    val employment: String,
    val period: PayPeriod,
    val expectedDate: LocalDate,
    val previous: Payslip,
)

/** One employment's payslips, oldest first, with what is missing or unmatched. */
data class EmploymentPayslips(
    val employment: String,
    val payslips: List<Payslip>,
    val missing: List<MissingPayslip>,
    val unmatchedSalaryPayments: List<Transfer>,
) {
    val unmatchedNetPay: List<Payslip> get() = payslips.filter { it.net != null && !it.netMatched }
    val needsAttention: Int get() = missing.size + unmatchedSalaryPayments.size + unmatchedNetPay.size
}

/**
 * Groups payslip transfers (every transfer with the `payslip` attribute) into payslips per employment and flags:
 * - **missing payslips**: a tax period skipped within a tax year, judged by how often the payslips either side of the
 *   gap come, so a change from weekly to fortnightly pay isn't a gap;
 * - **unmatched salary payments**: [salaryPayments] (transfers out of an employer's account, the account its gross pay
 *   comes from) that no payslip's net pay became;
 * - **net pay no other record observes**, read from [Payslip.netMatched].
 *
 * Pay days are read in [zone].
 */
fun planPayslips(
    transfers: List<PayslipTransfer>,
    salaryPayments: List<Transfer> = emptyList(),
    zone: TimeZone = TimeZone.of("Europe/London"),
): List<EmploymentPayslips> {
    val payslipTransferIds = transfers.mapTo(mutableSetOf()) { it.transferId }
    return transfers
        .groupBy { it.employment }
        .map { (employment, lines) ->
            val payslips =
                lines
                    // Two payslips of one pay day (a correction run beside the usual one) stay apart by their periods.
                    .groupBy { it.timestamp.toLocalDateTime(zone).date to it.period }
                    .map { (key, dayLines) -> Payslip(employment, key.first, period(key.first, dayLines), dayLines) }
                    .sortedWith(compareBy({ it.payDate }, { it.period?.number }))
            val employers =
                payslips.mapNotNullTo(mutableSetOf()) { payslip ->
                    payslip.lines
                        .firstOrNull {
                            it.line == PayslipLine.GROSS
                        }?.sourceAccountId
                }
            EmploymentPayslips(
                employment = employment,
                payslips = payslips,
                missing = missingPayslips(employment, payslips),
                unmatchedSalaryPayments =
                    salaryPayments
                        .filter { it.sourceAccountId in employers && it.id !in payslipTransferIds }
                        .sortedBy { it.timestamp },
            )
        }.sortedBy { it.employment }
}

/** The tax year a pay day falls in: the year whose 6 April starts it. */
fun taxYearOf(date: LocalDate): Int = if (date >= LocalDate(date.year, Month.APRIL, TAX_YEAR_START_DAY)) date.year else date.year - 1

private const val TAX_YEAR_START_DAY = 6

private val PERIOD = Regex("""^(\w+)\s+(\d+)$""")

private fun period(
    date: LocalDate,
    lines: List<PayslipTransfer>,
): PayPeriod? {
    val match = lines.firstNotNullOfOrNull { PERIOD.matchEntire(it.period.trim()) } ?: return null
    val kind = PayPeriodKind.of(match.groupValues[1]) ?: return null
    return PayPeriod(taxYearOf(date), kind, match.groupValues[2].toInt())
}

private fun missingPayslips(
    employment: String,
    payslips: List<Payslip>,
): List<MissingPayslip> =
    payslips
        .filter { it.period != null }
        .groupBy { checkNotNull(it.period).taxYear to it.period.kind }
        .flatMap { (_, year) ->
            val numbered = year.distinctBy { checkNotNull(it.period).number }.sortedBy { checkNotNull(it.period).number }
            val gaps = numbered.zipWithNext { a, b -> checkNotNull(b.period).number - checkNotNull(a.period).number }
            numbered.zipWithNext().flatMapIndexed { index, (previous, next) ->
                val from = checkNotNull(previous.period)
                val step = cadence(gaps, index)
                generateSequence(from.number + step) { it + step }
                    .takeWhile { it < checkNotNull(next.period).number }
                    .map { number ->
                        val period = from.copy(number = number)
                        MissingPayslip(employment, period, previous.payDate.plusPeriods(from.kind, number - from.number), previous)
                    }.toList()
            }
        }

// How many periods apart an employment pays around gap [index]: the wider of the gaps either side of it (the gap
// itself when it has no neighbour). So a gap counts as missing payslips only where the pay on both sides of it is more
// frequent, and a change from weekly to fortnightly pay is no gap.
private fun cadence(
    gaps: List<Int>,
    index: Int,
): Int = listOfNotNull(gaps.getOrNull(index - 1), gaps.getOrNull(index + 1)).maxOrNull() ?: gaps[index]

private fun LocalDate.plusPeriods(
    kind: PayPeriodKind,
    count: Int,
): LocalDate =
    when (kind) {
        PayPeriodKind.WEEK -> plus(count * DAYS_PER_WEEK, DateTimeUnit.DAY)
        PayPeriodKind.MONTH -> plus(DatePeriod(months = count))
    }

private const val DAYS_PER_WEEK = 7
