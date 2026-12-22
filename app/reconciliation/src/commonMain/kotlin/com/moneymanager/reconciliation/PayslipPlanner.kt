package com.moneymanager.reconciliation

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.absoluteValue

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
    override fun toString(): String = "${kind.label} ${if (number == UNKNOWN) "?" else number}"

    companion object {
        /** The number of a period nothing could tell: a person has to say it (the payslip form refuses it). */
        const val UNKNOWN = 0
    }
}

/**
 * One payslip: every transfer one employment's payslip of one pay day booked.
 *
 * [gross] is the gross pay (null when no line says it), [net] the amount paid and [deductions] what went elsewhere.
 * [netMatched] says another record, the bank's, observes the net pay too, and [mismatchedPayment] is the bank's payment
 * when it doesn't agree with it.
 */
data class Payslip(
    val employment: String,
    val payDate: LocalDate,
    val period: PayPeriod?,
    val lines: List<PayslipTransfer>,
    /**
     * The bank's record of this day's salary when it disagrees with [net] (or when the payslip has none): the employer paid that, within a few days of
     * the pay day, and no payslip's net pay matches it. Null when the net pay is matched or no payment is near.
     */
    val mismatchedPayment: Transfer? = null,
    /** The taxable pay worked out from the accumulations when the payslip prints none (see [taxable]). */
    val calculatedGrossTaxable: Money? = null,
    /** Each running total it prints, or should, against what the tax year's payslips add up to (see [withRunningTotals]). */
    val runningTotals: List<RunningTotalCheck> = emptyList(),
    /** It prints no running totals, though the employment's payslips do. */
    val lacksRunningTotals: Boolean = false,
    /** The payroll account the employment's payslips with a gross or net pay line name (see [payroll]). */
    val employmentPayroll: AccountId? = null,
) {
    val gross: Money? get() = lines.firstOrNull { it.line == PayslipLine.GROSS }?.amount
    val earnings: List<PayslipTransfer> get() = lines.filter { it.line == PayslipLine.EARNING }

    /** Expenses paid back with the salary: within [gross], but no pay. */
    val reimbursements: List<PayslipTransfer> get() = lines.filter { it.line == PayslipLine.REIMBURSEMENT }

    /** The gross pay without the [reimbursements]: what the running totals count, and the P60 where the taxable pay is unknown. */
    val pay: Money? get() = gross?.let { total -> reimbursements.fold(total) { sum, line -> sum - earned(line) } }
    val deductions: List<PayslipTransfer> get() = lines.filter { it.line == PayslipLine.DEDUCTION }
    val grossTaxable: PayslipTransfer? get() = lines.firstOrNull { it.line == PayslipLine.GROSS_TAXABLE }

    /** The running totals it prints: the tax year to date, each shown and never counted. */
    val accumulations: List<PayslipTransfer> get() = lines.filter { it.line?.accumulation == true }
    val accumulatedGrossTaxable: PayslipTransfer? get() = lines.firstOrNull { it.line == PayslipLine.ACCUMULATED_GROSS_TAXABLE }

    /** The taxable pay of this payslip: what it prints, else what its accumulations say. */
    val taxable: Money? get() = grossTaxable?.amount ?: calculatedGrossTaxable
    val net: PayslipTransfer? get() = lines.firstOrNull { it.line == PayslipLine.NET }
    val employerContributions: List<PayslipTransfer> get() = lines.filter { it.line == PayslipLine.EMPLOYER_CONTRIBUTION }
    val netMatched: Boolean get() = (net?.observationCount ?: 0) > 1

    /** The running totals that stop adding up here with no missing payslip to explain it. */
    val runningTotalBreaks: List<RunningTotalCheck> get() = runningTotals.filter { it.isBreak && it.afterGap == null }

    val missingRunningTotals: List<RunningTotalCheck> get() = runningTotals.filter { it.missing }

    /** Whether a person should check its running totals. */
    val runningTotalsNeedAttention: Boolean
        get() = lacksRunningTotals || runningTotalBreaks.isNotEmpty() || missingRunningTotals.isNotEmpty()

    /**
     * What the bank received less the net pay, when the bank's record of the salary disagrees with it. Null when the bank
     * received another currency: the two can't be subtracted, and the mismatch alone is shown.
     */
    val netDifference: Money?
        get() {
            val paid = mismatchedPayment?.amount ?: return null
            val net = net?.amount?.takeIf { it.asset == paid.asset } ?: return null
            return paid - net
        }

    /**
     * The employment's payroll account: where the gross pay goes, and where the net pay leaves from. A badly scanned
     * payslip may have neither line, and then it is the one the employment's other payslips name, when its lines touch
     * it, else the one account all its earnings and deductions touch that most of them flow through the usual way (an
     * earning into it, a deduction out of it). Null when nothing tells the payroll apart (a tax and a refund of it, and
     * no other payslip): its lines are then shown as printed rather than signed from a guess.
     */
    val payroll: AccountId?
        get() =
            lines.firstOrNull { it.line == PayslipLine.GROSS }?.targetAccountId
                ?: net?.sourceAccountId
                ?: employmentPayroll?.takeIf { account -> lines.any { account == it.sourceAccountId || account == it.targetAccountId } }
                ?: inferredPayroll()

    private fun inferredPayroll(): AccountId? {
        val shared =
            (deductions + earnings + reimbursements)
                .map { setOf(it.sourceAccountId, it.targetAccountId) }
                .reduceOrNull { all, accounts -> all intersect accounts }
                .orEmpty()
        // An earning paid into an account, or a deduction paid out of it, is the usual way through the payroll.
        val usual = (earnings + reimbursements).map { it.targetAccountId } + deductions.map { it.sourceAccountId }
        val counts = shared.associateWith { account -> usual.count { it == account } }
        val most = counts.values.maxOrNull() ?: return null
        return counts.filterValues { it == most }.keys.singleOrNull()
    }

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

    /**
     * Whether its lines are the whole payslip: its earnings and expenses make its gross pay, and the gross pay less its
     * deductions is its net pay. A badly scanned one, whose totals, tax or National Insurance were read as earnings, isn't,
     * so it is no payslip to fill another in from.
     */
    val addsUp: Boolean
        get() {
            val gross = gross ?: return false
            val paidIn = earnings + reimbursements
            if (imbalance?.isZero() != true || paidIn.any { it.amount.asset != gross.asset }) return false
            return paidIn.fold(Money.zero(gross.asset)) { total, line -> total + earned(line) } == gross
        }
}

/**
 * A payslip an employment should have and doesn't: a tax period skipped in the steps its neighbours take, or one a
 * person fills in for a salary payment no payslip explains. [expectedDate] is its pay day and [basis] the payslip a
 * person fills it in from: the one before a skipped period, else the nearest.
 */
data class MissingPayslip(
    val employment: String,
    val period: PayPeriod,
    val expectedDate: LocalDate,
    val basis: Payslip,
)

/** One employment's payslips, oldest first, with what is missing or unmatched. */
data class EmploymentPayslips(
    val employment: String,
    val payslips: List<Payslip>,
    val missing: List<MissingPayslip>,
    val unmatchedSalaryPayments: List<Transfer>,
    /** Every skipped period, including those a bank salary payment is listed for instead of in [missing]. */
    val gaps: List<MissingPayslip> = missing,
) {
    // A payslip with no net pay line is counted once the bank paid something on its day (the pair is one entry to check).
    val unmatchedNetPay: List<Payslip> get() = payslips.filter { if (it.net == null) it.mismatchedPayment != null else !it.netMatched }
    val needsAttention: Int get() =
        missing.size + unmatchedSalaryPayments.size + unmatchedNetPay.size +
            payslips.count { it.runningTotalsNeedAttention }
}

/**
 * Groups payslip transfers (every transfer with the `payslip` attribute) into payslips per employment and flags:
 * - **missing payslips**: a tax period skipped within a tax year, judged by how often the payslips either side of the
 *   gap come, so a change from weekly to fortnightly pay isn't a gap;
 * - **unmatched salary payments**: [salaryPayments] (transfers out of an employer's account, the account its gross pay
 *   comes from) that no payslip's net pay became. A missing payslip one of them pays (within a few days) is listed
 *   only as that payment;
 * - **net pay no other record observes**, read from [Payslip.netMatched];
 * - **running totals** that don't add up or aren't there (see [withRunningTotals]).
 *
 * Employments are listed latest paid first, as each one's payslips are in the list. Pay days are read in [zone].
 */
fun planPayslips(
    transfers: List<PayslipTransfer>,
    salaryPayments: List<Transfer> = emptyList(),
    zone: TimeZone = TimeZoneContext.System.get("Europe/London"),
): List<EmploymentPayslips> {
    val payslipTransferIds = transfers.mapTo(mutableSetOf()) { it.transferId }
    return transfers
        .groupBy { it.employment }
        .map { [employment, lines] ->
            val payslips = withEmploymentPayroll(payslipsOf(employment, lines, zone))
            val employers =
                payslips.mapNotNullTo(mutableSetOf()) { payslip ->
                    payslip.lines
                        .firstOrNull {
                            it.line == PayslipLine.GROSS
                        }?.sourceAccountId
                }
            val unmatched =
                salaryPayments
                    .filter { it.sourceAccountId in employers && it.id !in payslipTransferIds }
                    .sortedBy { it.timestamp }
            val gaps = missingPayslips(employment, payslips)
            val withMismatches = withRunningTotals(withCalculatedTaxable(pairMismatches(payslips, unmatched, zone), gaps), gaps)
            val paired = withMismatches.mapNotNullTo(mutableSetOf()) { it.mismatchedPayment?.id }
            val standalone = unmatched.filter { it.id !in paired }
            // A payment that is a payslip's mismatch says nothing about another period falling on its day.
            val paidOn = standalone.map { it.timestamp.toLocalDateTime(zone).date }
            // A payslip whose period was lost (a bad scan) fills the slot of its pay day: it is not missing too.
            val unnumbered = payslips.filter { it.period == null }.map { it.payDate }
            EmploymentPayslips(
                employment = employment,
                payslips = withMismatches,
                gaps = gaps,
                // A skipped period the bank paid is listed once, as its salary payment, which says what was received.
                missing =
                    gaps.filterNot { missing -> (paidOn + unnumbered).any { missing.isPaidOn(it) } },
                // A payment its payslip's net pay disagrees with is that payslip's mismatch, not a payment with no payslip.
                unmatchedSalaryPayments = standalone,
            )
        }.sortedWith(compareByDescending<EmploymentPayslips> { plan -> plan.payslips.maxOfOrNull { it.payDate } }.thenBy { it.employment })
}

// Each payslip whose net pay no bank record matched (or with no net pay line) is paired with a salary payment within a few days: the bank paid
// something else, so the pair is one entry with a mismatch, not two. The closest pairs are made first, so a payment goes
// to the payslip of its own day and every payment and payslip is in at most one pair.
private fun pairMismatches(
    payslips: List<Payslip>,
    payments: List<Transfer>,
    zone: TimeZone,
): List<Payslip> {
    val candidates =
        payslips.filter { it.net == null || !it.netMatched }.flatMap { payslip ->
            payments.mapNotNull { payment ->
                val days =
                    (
                        payment.timestamp
                            .toLocalDateTime(zone)
                            .date
                            .toEpochDays() - payslip.payDate.toEpochDays()
                    ).absoluteValue
                if (days <= PAY_DAY_SLACK_DAYS) Triple(days, payslip, payment) else null
            }
        }
    val pairs = mutableMapOf<Payslip, Transfer>()
    val taken = mutableSetOf<TransferId>()
    candidates.sortedWith(compareBy({ it.first }, { it.second.payDate }, { it.third.timestamp })).forEach { [_, payslip, payment] ->
        if (payslip !in pairs && payment.id !in taken) {
            pairs[payslip] = payment
            taken += payment.id
        }
    }
    return payslips.map { payslip -> pairs[payslip]?.let { payslip.copy(mismatchedPayment = it) } ?: payslip }
}

/** The tax year a pay day falls in: the year whose 6 April starts it. */
fun taxYearOf(date: LocalDate): Int = if (date >= LocalDate(date.year, Month.APRIL, TAX_YEAR_START_DAY)) date.year else date.year - 1

private const val TAX_YEAR_START_DAY = 6

// How far a pay day moves from its usual weekday (a bank holiday, a weekend).
private const val PAY_DAY_SLACK_DAYS = 3

/** Whether something dated [date] (a salary payment, a payslip with no period) stands for this skipped period. */
fun MissingPayslip.isPaidOn(date: LocalDate): Boolean =
    (date.toEpochDays() - expectedDate.toEpochDays()).absoluteValue <= PAY_DAY_SLACK_DAYS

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
        .groupBy { checkNotNull(it.period).kind }
        .flatMap { [kind, ofKind] ->
            // In pay-day order across tax years, so the periods skipped at a tax year's end count too.
            val dated = ofKind.distinctBy { it.period }.sortedWith(compareBy({ it.payDate }, { it.period?.number }))
            val gaps = dated.zipWithNext { a, b -> periodsBetween(a, b) }
            dated.zipWithNext().flatMapIndexed { index, [previous, next] ->
                val step = cadence(kind, gaps, index)
                if (step <= 0) return@flatMapIndexed emptyList()
                generateSequence(step) { it + step }
                    .takeWhile { it < gaps[index] }
                    .map { count ->
                        val date = previous.payDate.plusPeriods(kind, count)
                        MissingPayslip(employment, periodBetween(previous, next, date, count, gaps[index]), date, previous)
                    }.toList()
            }
        }
        // A misread period number (a February payslip read as Month 1) can make two gaps count on to the same period; it is
        // still one payslip missing, listed from the first gap that finds it.
        .distinctBy { it.period }

/**
 * The payslip to fill in for pay on [date] (a salary payment no payslip explains): started from the nearest payslip that
 * [adds up][Payslip.addsUp] (else the nearest), its tax period counted on from the nearest, or from one of the same tax
 * year when there is one. Null when no payslip says its period.
 */
fun EmploymentPayslips.fillInOn(date: LocalDate): MissingPayslip? {
    val numbered = payslips.filter { it.period != null }
    val nearest = numbered.minByOrNull { (it.payDate.toEpochDays() - date.toEpochDays()).absoluteValue } ?: return null
    // The lines come from the nearest payslip that adds up, so a bad scan's misread lines aren't copied.
    val basis = nearestWhole(date) ?: nearest
    val kind = checkNotNull(nearest.period).kind
    val sameYear =
        numbered
            .filter { checkNotNull(it.period).kind == kind && it.period.taxYear == taxYearOf(date) }
            .minByOrNull { (it.payDate.toEpochDays() - date.toEpochDays()).absoluteValue }
    val counted = sameYear ?: nearest
    val period =
        if (sameYear != null) {
            checkNotNull(counted.period).copy(number = counted.period.number + periodsBetween(kind, counted.payDate, date))
        } else {
            periodOn(date, kind, offsetOf(counted))
        }
    return MissingPayslip(employment, checked(period, date), date, basis)
}

/** The payslip nearest [date] that [adds up][Payslip.addsUp], if any does. */
internal fun EmploymentPayslips.nearestWhole(date: LocalDate): Payslip? =
    payslips.filter { it.addsUp }.minByOrNull { (it.payDate.toEpochDays() - date.toEpochDays()).absoluteValue }

// The most periods of [kind] a tax year numbers: 12 months, and up to week 54 for a fortnightly or four-weekly payroll.
private fun maxPeriods(kind: PayPeriodKind): Int =
    when (kind) {
        PayPeriodKind.WEEK -> MAX_TAX_WEEKS
        PayPeriodKind.MONTH -> MONTHS_PER_TAX_YEAR
    }

private const val MAX_TAX_WEEKS = 54
private const val MONTHS_PER_TAX_YEAR = 12

/**
 * The tax period [payslip] is edited under: the one it says, else (a scan that lost it) counted from its neighbours as
 * [fillInOn] does, else the tax month its pay day falls in.
 */
fun EmploymentPayslips.periodOf(payslip: Payslip): PayPeriod =
    payslip.period
        ?: fillInOn(payslip.payDate)?.period
        ?: checked(periodOn(payslip.payDate, PayPeriodKind.MONTH, offset = 0), payslip.payDate)

// [period] for a payslip on [date] when it can be its period, else that period with its number unknown, for a person to
// say: counted on past the tax year's end (a Month 12 paid early, then another payslip before 6 April) it names no
// period, and one another payslip of the employment already has would make two of it.
private fun EmploymentPayslips.checked(
    period: PayPeriod,
    date: LocalDate,
): PayPeriod {
    val taken = payslips.any { it.period == period && it.payDate != date }
    return if (period.number in 1..maxPeriods(period.kind) && !taken) period else period.copy(number = PayPeriod.UNKNOWN)
}

// Each payslip told the payroll account its employment's payslips name: the account most of their gross pay goes to
// (or, without a gross line, their net pay leaves from), for a payslip whose own lines don't say.
private fun withEmploymentPayroll(payslips: List<Payslip>): List<Payslip> {
    val named =
        payslips
            .mapNotNull { payslip ->
                payslip.lines.firstOrNull { it.line == PayslipLine.GROSS }?.targetAccountId ?: payslip.net?.sourceAccountId
            }.groupingBy { it }
            .eachCount()
    val most = named.values.maxOrNull() ?: return payslips
    val payroll = named.filterValues { it == most }.keys.singleOrNull() ?: return payslips
    return payslips.map { it.copy(employmentPayroll = payroll) }
}

// The period a skipped pay day [date], [count] periods after [previous] and [gap] before [next], falls in: counted from
// whichever of the two shares its tax year, else from the start of its own.
private fun periodBetween(
    previous: Payslip,
    next: Payslip,
    date: LocalDate,
    count: Int,
    gap: Int,
): PayPeriod {
    val from = checkNotNull(previous.period)
    val to = checkNotNull(next.period)
    return when (taxYearOf(date)) {
        from.taxYear -> from.copy(number = from.number + count)
        to.taxYear -> to.copy(number = to.number - (gap - count))
        else -> periodOn(date, from.kind, offsetOf(previous))
    }
}

// How many periods [b] comes after [a]: their period numbers' difference within a tax year, else counted by date.
private fun periodsBetween(
    a: Payslip,
    b: Payslip,
): Int {
    val from = checkNotNull(a.period)
    val to = checkNotNull(b.period)
    return if (from.taxYear == to.taxYear) to.number - from.number else periodsBetween(from.kind, a.payDate, b.payDate)
}

private fun periodsBetween(
    kind: PayPeriodKind,
    from: LocalDate,
    to: LocalDate,
): Int =
    when (kind) {
        PayPeriodKind.WEEK -> (to.toEpochDays() - from.toEpochDays() + DAYS_PER_WEEK / 2).toInt().floorDiv(DAYS_PER_WEEK)
        PayPeriodKind.MONTH -> (to.year - from.year) * MONTHS_PER_YEAR + (to.month.ordinal - from.month.ordinal)
    }

// The period [date] falls in, numbered as the employment numbers its periods: [offset] from the tax year's own count
// (an employer may number a fortnight by its last week).
private fun periodOn(
    date: LocalDate,
    kind: PayPeriodKind,
    offset: Int,
): PayPeriod {
    val taxYear = taxYearOf(date)
    return PayPeriod(taxYear, kind, taxPeriodIndex(date, kind) + offset)
}

private fun offsetOf(payslip: Payslip): Int {
    val period = checkNotNull(payslip.period)
    return period.number - taxPeriodIndex(payslip.payDate, period.kind)
}

// The tax week or month [date] falls in, counting from 1 at 6 April.
private fun taxPeriodIndex(
    date: LocalDate,
    kind: PayPeriodKind,
): Int {
    val start = LocalDate(taxYearOf(date), Month.APRIL, TAX_YEAR_START_DAY)
    return when (kind) {
        PayPeriodKind.WEEK -> (date.toEpochDays() - start.toEpochDays()).toInt() / DAYS_PER_WEEK + 1
        PayPeriodKind.MONTH -> periodsBetween(kind, start, date) - (if (date.day < TAX_YEAR_START_DAY) 1 else 0) + 1
    }
}

// How many periods apart an employment pays around gap [index]. Weekly pay may be fortnightly or four-weekly, so it is the
// wider of the gaps either side of it (the gap itself when it has no neighbour): a gap counts as missing payslips only
// where the pay on both sides of it is more frequent, and a change from weekly to fortnightly pay is no gap. Monthly pay
// is every month, so every month skipped is missing, however many others are.
private fun cadence(
    kind: PayPeriodKind,
    gaps: List<Int>,
    index: Int,
): Int =
    if (kind == PayPeriodKind.MONTH) {
        minOf(1, gaps[index])
    } else {
        listOfNotNull(gaps.getOrNull(index - 1), gaps.getOrNull(index + 1)).maxOrNull() ?: gaps[index]
    }

private fun LocalDate.plusPeriods(
    kind: PayPeriodKind,
    count: Int,
): LocalDate =
    when (kind) {
        PayPeriodKind.WEEK -> plus(count * DAYS_PER_WEEK, DateTimeUnit.DAY)
        PayPeriodKind.MONTH -> plus(DatePeriod(months = count))
    }

private const val DAYS_PER_WEEK = 7
private const val MONTHS_PER_YEAR = 12

/**
 * Groups one employment's lines into payslips by pay day and period (two payslips of one pay day, a correction run
 * beside the usual one, stay apart by their periods).
 *
 * A net line takes the date of its transaction, and once the bank's record of the net pay is merged into it, that is the
 * day the money arrived, which can be a day after the payslip's own pay day. So the other lines decide the payslips, and a
 * net line joins the one of its period whose pay day is nearest (within [PAY_DAY_SLACK_DAYS]), else stands alone.
 */
private fun payslipsOf(
    employment: String,
    lines: List<PayslipTransfer>,
    zone: TimeZone,
): List<Payslip> {
    val [netLines, otherLines] = lines.partition { it.line == PayslipLine.NET }
    val groups =
        otherLines
            .groupBy { it.timestamp.toLocalDateTime(zone).date to it.period }
            .mapValuesTo(linkedMapOf()) { it.value.toMutableList() }
    // Only these can take a net line in: a net line standing alone never absorbs another.
    val payslipKeys = groups.keys.toList()
    for (net in netLines) {
        val date = net.timestamp.toLocalDateTime(zone).date
        val home =
            payslipKeys
                .filter { it.second == net.period }
                .minByOrNull { (it.first.toEpochDays() - date.toEpochDays()).absoluteValue }
                ?.takeIf { (it.first.toEpochDays() - date.toEpochDays()).absoluteValue <= PAY_DAY_SLACK_DAYS }
        groups.getOrPut(home ?: (date to net.period)) { mutableListOf() }.add(net)
    }
    return groups
        .map { [key, dayLines] -> Payslip(employment, key.first, period(key.first, dayLines), dayLines) }
        .sortedWith(compareBy({ it.payDate }, { it.period?.number }))
}

/**
 * Works out the taxable pay of each payslip that prints none from the running totals: its accumulated taxable pay less
 * the previous payslip's of the same tax year (nothing before the year's first period). That is only known when the
 * previous payslip is there, with its own accumulation, and no period was skipped between them.
 */
private fun withCalculatedTaxable(
    payslips: List<Payslip>,
    gaps: List<MissingPayslip>,
): List<Payslip> {
    val byYearAndKind =
        payslips.filter { it.period != null }.groupBy { checkNotNull(it.period).let { period -> period.taxYear to period.kind } }
    return payslips.map { payslip ->
        val period = payslip.period
        val accumulated = payslip.accumulatedGrossTaxable?.amount
        if (period == null || accumulated == null || payslip.grossTaxable != null) return@map payslip
        val sameYear = byYearAndKind.getValue(period.taxYear to period.kind)
        val previous =
            sameYear
                .filter { checkNotNull(it.period).number < period.number }
                .maxByOrNull { checkNotNull(it.period).number }
        val before: Money? =
            when {
                previous == null -> if (period.number == 1) Money.zero(accumulated.asset) else null
                gaps.any { skipped -> skipped.skipsBetween(checkNotNull(previous.period), period) } -> null
                else -> previous.accumulatedGrossTaxable?.amount
            }
        val derived = before?.let { accumulated - it }
        // A total that fell is a break of the running totals, not a taxable pay.
        if (derived == null || derived.isNegative()) payslip else payslip.copy(calculatedGrossTaxable = derived)
    }
}

private fun MissingPayslip.skipsBetween(
    from: PayPeriod,
    to: PayPeriod,
): Boolean = period.taxYear == to.taxYear && period.kind == to.kind && period.number in from.number..to.number
