package com.moneymanager.reconciliation

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Asset
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import kotlinx.datetime.LocalDate

/** What a running total is of: a [PayslipFigure] (a sacrifice per provider), else the label the lines share with it. */
data class RunningTotalKey(
    val figure: PayslipFigure?,
    /** The label, lower case, when there is no [figure]; the provider of a salary sacrifice. */
    val name: String = "",
)

/**
 * One running total of one payslip, against what the tax year's payslips up to it add up to.
 *
 * @property label What the employment's payslips call it.
 * @property previous The running total the payslip before it printed.
 * @property period What this payslip's own lines add to it, null when they don't say (a payslip printing no taxable pay).
 * @property expected What it should print: the previous payslips' total plus [period]. Null when nothing says.
 * @property printed What it prints, null when it prints none.
 * @property carried How far the totals were already from the payslips' sums before this one: pay from before the first
 *   payslip imported, or an earlier break.
 * @property transfer The line printing it.
 * @property missing It should print this running total and doesn't.
 * @property afterGap The payslip missing since the previous running total, which likely explains a difference.
 */
data class RunningTotalCheck(
    val key: RunningTotalKey,
    val label: String,
    val previous: Money?,
    val period: Money?,
    val expected: Money?,
    val printed: Money?,
    val carried: Money?,
    val transfer: PayslipTransfer?,
    val missing: Boolean = false,
    val afterGap: MissingPayslip? = null,
) {
    /** [printed] less [expected]. */
    val difference: Money? get() = if (printed != null && expected != null) printed - expected else null

    /** The running totals stop adding up here. */
    val isBreak: Boolean
        get() = difference?.let { it.abs() > Money.fromDisplayValue(BigDecimal(RUNNING_TOTAL_TOLERANCE), it.asset) } ?: false
}

// A payslip's rounding can differ from its running totals' by a penny.
private const val RUNNING_TOTAL_TOLERANCE = "0.01"

private const val YEAR_TO_DATE_PREFIX = "Year to date "

/** The label of a running total line, without its `Year to date` prefix. */
val PayslipTransfer.runningTotalLabel: String get() = description.removePrefix(YEAR_TO_DATE_PREFIX).trim()

private fun keyOfLabel(label: String): RunningTotalKey =
    when (val figure = figureOf(label)) {
        null -> RunningTotalKey(null, label.trim().lowercase())
        PayslipFigure.PENSION_SACRIFICE -> RunningTotalKey(figure, sacrificeProvider(label))
        else -> RunningTotalKey(figure)
    }

private fun keyOfTotal(line: PayslipTransfer): RunningTotalKey =
    when (line.line) {
        PayslipLine.ACCUMULATED_GROSS -> RunningTotalKey(PayslipFigure.GROSS_PAY)
        PayslipLine.ACCUMULATED_GROSS_TAXABLE -> RunningTotalKey(PayslipFigure.TAXABLE_PAY)
        else -> keyOfLabel(line.runningTotalLabel)
    }

// The deductions HMRC takes are nothing on a payslip that has no line of them. Anything else without a line anywhere in
// the employment was never booked as a line, so its running total can't be added up.
private val STATUTORY =
    setOf(PayslipFigure.TAX, PayslipFigure.EMPLOYEE_NI, PayslipFigure.STUDENT_LOAN, PayslipFigure.POSTGRADUATE_LOAN)

// The lines of the payslip itself that a running total of [key] adds up.
private fun Payslip.linesOf(key: RunningTotalKey): List<Money> =
    deductions.filter { keyOfLabel(it.description) == key }.map { deducted(it) } +
        employerContributions.filter { keyOfLabel(it.description) == key }.map { contributed(it) } +
        // A salary sacrifice is printed as a negative earning and runs to date as what was sacrificed.
        earnings
            .filter { (key.figure == null || key.figure == PayslipFigure.PENSION_SACRIFICE) && keyOfLabel(it.description) == key }
            .map { -earned(it) }

/** What this payslip's own lines add to the running total of [key], or null when they don't say. */
internal fun Payslip.periodAmount(
    key: RunningTotalKey,
    asset: Asset,
    booked: Set<RunningTotalKey>,
): Money? =
    when (key.figure) {
        PayslipFigure.GROSS_PAY -> {
            pay ?: earnings.map { earned(it) }.reduceOrNull(Money::plus)
        }

        PayslipFigure.TAXABLE_PAY -> {
            grossTaxable?.amount
        }

        else -> {
            if (key.figure in STATUTORY || key in booked) linesOf(key).fold(Money.zero(asset), Money::plus) else null
        }
    }

private fun bookedKeys(payslips: List<Payslip>): Set<RunningTotalKey> =
    payslips.flatMapTo(mutableSetOf()) { payslip ->
        (payslip.deductions + payslip.employerContributions + payslip.earnings).map { keyOfLabel(it.description) }
    }

// One running total as it is followed through a tax year.
private class Chain(
    val key: RunningTotalKey,
    var label: String,
    asset: Asset,
    fromTheStart: Boolean,
) {
    private val zero = Money.zero(asset)

    // The payslips' own lines added up so far, and how far the printed totals are from that (null until one says).
    var sum: Money = zero
    var offset: Money? = if (fromTheStart) zero else null
    var previous: Money? = if (fromTheStart) zero else null
    var checkedOn: Payslip? = null

    fun follow(
        payslip: Payslip,
        period: Money?,
        gap: (since: Payslip?) -> MissingPayslip?,
    ): RunningTotalCheck {
        val lines = payslip.accumulations.filter { keyOfTotal(it) == key }
        val printed = lines.map { it.amount }.reduceOrNull(Money::plus)
        lines.firstOrNull()?.let { label = it.runningTotalLabel }
        val before = previous
        val carried = offset
        val expected: Money?
        if (period != null) {
            sum += period
            expected = carried?.let { sum + it }
        } else {
            // Nothing says what this payslip adds, so its total is taken on trust unless it fell.
            expected = if (printed != null && before != null && printed < before) before else null
        }
        if (printed != null) {
            offset = printed - sum
            previous = printed
        } else if (period == null) {
            offset = null
            previous = null
        } else {
            previous = expected
        }
        val check =
            RunningTotalCheck(
                key = key,
                label = label,
                previous = before,
                period = period,
                expected = expected,
                printed = printed,
                carried = carried,
                transfer = lines.firstOrNull(),
                afterGap = gap(checkedOn),
            )
        if (printed != null) checkedOn = payslip
        return check
    }
}

/**
 * Checks every running total the payslips print against the sum of their own lines over each tax year, and flags the
 * running totals a payslip should print and doesn't. Each payslip gets its [Payslip.runningTotals].
 *
 * A total is followed through the year in pay-day order, from nothing when the year's first payslip is its first period,
 * else from the first total printed. It breaks where the difference between what is printed and what adds up changes,
 * so one wrong payslip is one break, not one per payslip after it.
 *
 * A payslip is missing a running total when the employment prints them and it prints none, or it lacks one the other
 * payslips of its tax year print and that has something to show.
 */
internal fun withRunningTotals(
    payslips: List<Payslip>,
    gaps: List<MissingPayslip>,
): List<Payslip> {
    val employmentPrints = payslips.any { it.accumulations.isNotEmpty() }
    if (!employmentPrints) return payslips
    val booked = bookedKeys(payslips)
    val checked =
        payslips.groupBy { taxYearOf(it.payDate) }.flatMap { [taxYear, ofYear] ->
            val ordered = ofYear.sortedWith(compareBy({ it.payDate }, { it.period?.number }))
            val chains =
                ordered
                    .flatMap { it.accumulations }
                    .distinctBy { keyOfTotal(it) }
                    .map { line ->
                        val key = keyOfTotal(line)
                        Chain(
                            key = key,
                            label = line.runningTotalLabel,
                            asset = line.amount.asset,
                            fromTheStart = ordered.first().period?.number == 1,
                        )
                    }.sortedBy { it.key.figure?.ordinal ?: PayslipFigure.entries.size }
            ordered.map { payslip ->
                val printsNone = payslip.accumulations.isEmpty()
                val checks =
                    chains.map { chain ->
                        val asset =
                            payslip.lines
                                .first()
                                .amount.asset
                        val check =
                            chain.follow(payslip, payslip.periodAmount(chain.key, asset, booked)) { since ->
                                gaps.firstOrNull { missing ->
                                    // Until a total prints, a gap anywhere since the year started explains a difference.
                                    missing.period.taxYear == taxYear && (since == null || missing.expectedDate > since.payDate) &&
                                        missing.expectedDate < payslip.payDate
                                }
                            }
                        val nothingYet = (check.expected ?: check.period)?.isZero() == true
                        check.copy(missing = check.printed == null && (printsNone || !nothingYet))
                    }
                payslip.copy(
                    runningTotals = checks.filter { it.printed != null || it.missing },
                    lacksRunningTotals = printsNone,
                )
            }
        }
    val byPayslip = checked.associateBy { it.payDate to it.lines }
    return payslips.map { byPayslip.getValue(it.payDate to it.lines) }
}

/**
 * The running totals the payslip of [missing] should print. From the last total printed before it: that total plus what
 * every payslip and skipped period since adds, [missing] itself included. With none before it in its tax year (the
 * year's first payslips are missing, or a scan lost their totals), from the first total printed after it: that total less
 * what every payslip and skipped period after [missing] adds, up to that payslip (one whose period is known, else none).
 * A skipped period counts as the basis it is filled in from, a period nothing imported stands for (before the year's
 * first payslip or after its last) as [missing]'s basis, and a payslip that doesn't [add up][Payslip.addsUp] (a bad
 * scan) as the nearest one that does.
 * Labelled as the employment labels them.
 */
fun EmploymentPayslips.expectedRunningTotals(missing: MissingPayslip): List<Pair<String, Money>> {
    val ofYear = payslips.filter { taxYearOf(it.payDate) == missing.period.taxYear }
    val printing = ofYear.filter { it.accumulations.isNotEmpty() }
    val before = printing.filter { it.payDate < missing.expectedDate }.maxByOrNull { it.payDate }
    if (before != null) {
        val added =
            (periodsBetween(missing, ofYear, before, missing.expectedDate, before.period, missing.period) ?: return emptyList()) +
                missing.basis
        return expectedTotals(before, added) { previous, period -> previous + period }
    }
    // With no earlier total to add to, the tax year's first period starts from nothing.
    if (missing.period.number == 1) {
        val model = payslips.lastOrNull { it.accumulations.isNotEmpty() } ?: return emptyList()
        return expectedTotals(model, listOf(missing.basis), zeroPrevious = true) { previous, period -> previous + period }
    }
    // Worked back only from a payslip whose period is known, so the periods it counts since [missing] are too.
    val later = printing.filter { it.payDate > missing.expectedDate && it.period != null }
    if (missing.period.number == PayPeriod.UNKNOWN) return emptyList()
    val after = later.filter { it.addsUp }.minByOrNull { it.payDate } ?: later.minByOrNull { it.payDate } ?: return emptyList()
    val since =
        (periodsBetween(missing, ofYear, after, missing.expectedDate, missing.period, after.period) ?: return emptyList()) +
            ofYear.filter { it.payDate == after.payDate }.map { standIn(it) }
    return expectedTotals(after, since) { total, period -> total - period }
}

// What each pay period of [missing]'s tax year strictly between [from] (the [anchor]'s pay day or [missing]'s) and
// [to] adds: a payslip as itself, or the nearest payslip that adds up when it is a bad scan; a skipped period as its
// basis; and a period no payslip or gap stands for (before the year's first payslip, after its last) as [missing]'s
// basis. Those are counted from [low] and [high], the periods either end, at the employment's pay cadence. Null when
// that cadence is too uncertain to count them.
private fun EmploymentPayslips.periodsBetween(
    missing: MissingPayslip,
    ofYear: List<Payslip>,
    anchor: Payslip,
    from: LocalDate,
    low: PayPeriod?,
    high: PayPeriod?,
): List<Payslip>? {
    val [start, end] = if (anchor.payDate < from) anchor.payDate to from else from to anchor.payDate
    val between = ofYear.filter { it.payDate > start && it.payDate < end }
    val skipped =
        gaps.filter { gap ->
            gap.period.taxYear == missing.period.taxYear && gap.period != missing.period &&
                gap.expectedDate > start && gap.expectedDate < end &&
                // A payslip whose period was lost is that period, and is counted already (or, the anchor, printed).
                (between + anchor).none { it.period == null && gap.isPaidOn(it.payDate) }
        }
    val counted = between.distinctBy { it.period ?: it.payDate } + skipped.map { it.basis }
    val unrepresented = ((payPeriodsBetween(low, high) ?: return null) - counted.size).coerceAtLeast(0)
    return (between + skipped.map { it.basis } + List(unrepresented) { missing.basis }).map { standIn(it) }
}

// How many pay periods lie strictly between [low] and [high] at the employment's cadence: every month for monthly pay (as
// the planner counts a skipped month missing), else the smallest step between its payslips' periods of that kind in a tax
// year (a fortnightly payroll numbering only even weeks). Nothing when either period is unknown. Null when periods lie
// between and a weekly cadence isn't established: a step above one seen only once (Weeks 5 and 7 alone) may as well be a
// weekly payroll missing a payslip.
private fun EmploymentPayslips.payPeriodsBetween(
    low: PayPeriod?,
    high: PayPeriod?,
): Int? {
    if (low == null || high == null) return 0
    if (low.kind != high.kind || low.taxYear != high.taxYear) return 0
    if (low.number == PayPeriod.UNKNOWN || high.number == PayPeriod.UNKNOWN) return 0
    val distance = high.number - low.number
    if (distance <= 1) return 0
    if (low.kind == PayPeriodKind.MONTH) return distance - 1
    val steps =
        payslips
            .mapNotNull { it.period?.takeIf { period -> period.kind == low.kind && period.number != PayPeriod.UNKNOWN } }
            .groupBy { it.taxYear }
            .values
            .flatMap { year ->
                year
                    .map { it.number }
                    .distinct()
                    .sorted()
                    .zipWithNext { a, b -> b - a }
            }
    val step = steps.minOrNull() ?: return null
    if (step > 1 && steps.count { it == step } < 2) return null
    return (distance / step - 1).coerceAtLeast(0)
}

// [payslip], or when a bad scan misread it, the nearest payslip that adds up.
private fun EmploymentPayslips.standIn(payslip: Payslip): Payslip =
    if (payslip.addsUp) payslip else nearestWhole(payslip.payDate) ?: payslip

// Each of [model]'s running totals, [combine]d with what [payslips] add to it. A total one of them can't say is left out.
private fun EmploymentPayslips.expectedTotals(
    model: Payslip,
    payslips: List<Payslip>,
    zeroPrevious: Boolean = false,
    combine: (Money, Money) -> Money,
): List<Pair<String, Money>> {
    val booked = bookedKeys(this.payslips)
    return model.accumulations.distinctBy { keyOfTotal(it) }.mapNotNull { line ->
        val key = keyOfTotal(line)
        val period =
            payslips
                .map { it.periodAmount(key, line.amount.asset, booked) ?: return@mapNotNull null }
                .fold(Money.zero(line.amount.asset), Money::plus)
        val printed =
            if (zeroPrevious) {
                Money.zero(line.amount.asset)
            } else {
                model.accumulations
                    .filter { keyOfTotal(it) == key }
                    .map { it.amount }
                    .reduce(Money::plus)
            }
        line.runningTotalLabel to combine(printed, period)
    }
}
