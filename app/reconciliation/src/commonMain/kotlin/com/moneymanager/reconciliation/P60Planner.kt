package com.moneymanager.reconciliation

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Asset
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.P60Line
import com.moneymanager.domain.model.P60Transfer
import com.moneymanager.domain.model.PayslipLine
import kotlin.math.abs

/** One figure a P60 certifies and the payslips of its tax year add up to. */
enum class P60Figure(
    val label: String,
    val line: P60Line,
) {
    PAY("Pay", P60Line.PAY),
    TAX("Income tax", P60Line.TAX),
    NATIONAL_INSURANCE("National Insurance", P60Line.NATIONAL_INSURANCE),
    STUDENT_LOAN("Student loan", P60Line.STUDENT_LOAN),
    POSTGRADUATE_LOAN("Postgraduate loan", P60Line.POSTGRADUATE_LOAN),
}

/**
 * A [figure] as the P60 certifies it ([p60], null when no P60 says it) and as the year's payslips add up ([payslips]).
 * [difference] is the P60's less the payslips', null when either is missing.
 */
data class FigureCheck(
    val figure: P60Figure,
    val p60: Money?,
    val payslips: Money?,
) {
    val difference: Money? get() = if (p60 != null && payslips != null) p60 - payslips else null

    /** Whether the two agree to within a pound: a P60 and a payslip round pence differently. */
    val agrees: Boolean
        get() = difference?.let { it.abs() <= Money.fromDisplayValue(BigDecimal(TOLERANCE), it.asset) } ?: false
}

/** Whether a tax year's P60 and payslips agree. */
enum class P60Status {
    /** Every figure agrees to within a pound. */
    MATCHES,

    /** At least one figure differs. */
    DIFFERS,

    /** There is a P60 and no payslip. */
    NO_PAYSLIPS,

    /** There are payslips and no P60. */
    NO_P60,
}

/**
 * One tax year of one employment: its P60 (if there is one), the payslips paid in it and how the two add up.
 *
 * @property figures One check per figure the P60 certifies or the payslips contain, pay first.
 * @property missing The payslips' missing periods in this year: the likely cause of a shortfall.
 */
data class TaxYearP60(
    val employment: String,
    val taxYear: Int,
    val p60: List<P60Transfer>,
    val payslips: List<Payslip>,
    val missing: List<MissingPayslip>,
    val figures: List<FigureCheck>,
) {
    val taxCode: String get() = p60.firstNotNullOfOrNull { it.taxCode.takeIf(String::isNotBlank) }.orEmpty()
    val niLetter: String get() = p60.firstNotNullOfOrNull { it.niLetter.takeIf(String::isNotBlank) }.orEmpty()
    val niBands: String get() = p60.firstNotNullOfOrNull { it.niBands.takeIf(String::isNotBlank) }.orEmpty()

    val status: P60Status
        get() =
            when {
                p60.isEmpty() -> P60Status.NO_P60
                payslips.isEmpty() -> P60Status.NO_PAYSLIPS
                figures.all { it.agrees } -> P60Status.MATCHES
                else -> P60Status.DIFFERS
            }

    val needsAttention: Boolean get() = status != P60Status.MATCHES

    /** The P60 a person would fill in for a year without one, from what its payslips add up to. */
    fun suggested(): P60Draft =
        P60Draft(
            employment = employment,
            taxYear = taxYear,
            figures = figures.mapNotNull { check -> check.payslips?.let { check.figure to it } }.toMap(),
            taxCode = taxCodeOf(payslips),
            niLetter = "",
            niBands = "",
        )
}

/** A P60 to fill in: [figures] as its payslips add up, and the tax code the last payslip carries, if it names one. */
data class P60Draft(
    val employment: String,
    val taxYear: Int,
    val figures: Map<P60Figure, Money>,
    val taxCode: String,
    val niLetter: String,
    val niBands: String,
)

/** One employment's tax years, oldest first. */
data class EmploymentP60s(
    val employment: String,
    val years: List<TaxYearP60>,
) {
    val needsAttention: Int get() = years.count { it.needsAttention }

    /**
     * The P60 to start from for [taxYear]: that year's own P60 or, with none, what its payslips add up to, with the tax
     * code, National Insurance letter and bands a draft can't know taken from the nearest other year's P60 (the one
     * before, on a tie). Null when the employment has no such year and no P60 to learn from.
     */
    fun draftFor(taxYear: Int): P60Draft? {
        val year = years.firstOrNull { it.taxYear == taxYear }
        val neighbour =
            years
                .filter { it.taxYear != taxYear && it.p60.isNotEmpty() }
                .minWithOrNull(compareBy({ abs(it.taxYear - taxYear) }, { it.taxYear }))
        val base = year?.suggested() ?: neighbour?.let { P60Draft(employment, taxYear, emptyMap(), "", "", "") } ?: return null
        val own = year?.takeIf { it.p60.isNotEmpty() }
        return base.copy(
            figures = own?.figures?.mapNotNull { check -> check.p60?.let { check.figure to it } }?.toMap() ?: base.figures,
            taxCode =
                own
                    ?.taxCode
                    .orEmpty()
                    .ifBlank { base.taxCode }
                    .ifBlank { neighbour?.taxCode.orEmpty() },
            niLetter = own?.niLetter.orEmpty().ifBlank { neighbour?.niLetter.orEmpty() },
            niBands = own?.niBands.orEmpty().ifBlank { neighbour?.niBands.orEmpty() },
        )
    }
}

/**
 * Checks every P60 against the payslips of its tax year, per employment: pay (the gross pay), tax, employee National
 * Insurance and student and postgraduate loans, each the sum of the year's payslips against the P60's own figure.
 * A year with payslips and no P60, and a P60 with no payslips, are listed too. [payslips] is [planPayslips]'s plan.
 *
 * A deduction is read as tax, National Insurance or a loan from its label, as payslips name them, and a refund (a
 * deduction coming back into the payroll account) subtracts.
 */
fun planP60s(
    p60: List<P60Transfer>,
    payslips: List<EmploymentPayslips>,
): List<EmploymentP60s> {
    val p60ByEmployment = p60.filter { it.taxYear != null }.groupBy { it.employment }
    val payslipsByEmployment = payslips.associateBy { it.employment }
    return (p60ByEmployment.keys + payslipsByEmployment.keys)
        .sorted()
        .map { employment ->
            val plan = payslipsByEmployment[employment]
            val ofEmployment = plan?.payslips.orEmpty()
            val p60Years = p60ByEmployment[employment].orEmpty().groupBy { checkNotNull(it.taxYear) }
            val payslipYears = ofEmployment.groupBy { taxYearOf(it.payDate) }
            EmploymentP60s(
                employment = employment,
                years =
                    (p60Years.keys + payslipYears.keys).sorted().map { year ->
                        val yearPayslips = payslipYears[year].orEmpty()
                        val yearP60 = p60Years[year].orEmpty()
                        TaxYearP60(
                            employment = employment,
                            taxYear = year,
                            p60 = yearP60,
                            payslips = yearPayslips,
                            missing = plan?.gaps.orEmpty().filter { it.period.taxYear == year },
                            figures = figureChecks(yearP60, yearPayslips),
                        )
                    },
            )
        }
}

private fun figureChecks(
    p60: List<P60Transfer>,
    payslips: List<Payslip>,
): List<FigureCheck> {
    val asset =
        p60.firstOrNull()?.amount?.asset ?: payslips.firstNotNullOfOrNull {
            it.lines
                .firstOrNull()
                ?.amount
                ?.asset
        }
    return P60Figure.entries.mapNotNull { figure ->
        val certified =
            p60
                .filter { it.line == figure.line }
                .takeIf { it.isNotEmpty() }
                ?.map { it.amount }
                ?.reduce(Money::plus)
        val added =
            if (payslips.isEmpty() || asset == null) null else payslipFigure(figure, payslips, asset)
        // A loan appears only where either side has one; pay, tax and National Insurance are always checked.
        val optional = figure == P60Figure.STUDENT_LOAN || figure == P60Figure.POSTGRADUATE_LOAN
        val noPayslipAmount = added == null || added.isZero()
        if (optional && certified == null && noPayslipAmount) {
            null
        } else if (certified == null && added == null) {
            null
        } else {
            FigureCheck(figure, certified, added)
        }
    }
}

private fun payslipFigure(
    figure: P60Figure,
    payslips: List<Payslip>,
    asset: Asset,
): Money =
    payslips.fold(Money.zero(asset)) { total, payslip ->
        when (figure) {
            P60Figure.PAY -> {
                payslip.gross?.let { total + it } ?: total
            }

            else -> {
                val payroll = payslip.lines.firstOrNull { it.line == PayslipLine.GROSS }?.targetAccountId
                payslip.deductions
                    .filter { deductionFigure(it.description) == figure }
                    .fold(total) { sum, line -> if (line.targetAccountId == payroll) sum - line.amount else sum + line.amount }
            }
        }
    }

private val TAX_LABEL = Regex("""^Tax\b""", RegexOption.IGNORE_CASE)
private val NI_LABEL = Regex("""^(?:NI\b|National Insurance)""", RegexOption.IGNORE_CASE)
private val STUDENT_LOAN_LABEL = Regex("""^Student Loan""", RegexOption.IGNORE_CASE)
private val POSTGRADUATE_LOAN_LABEL = Regex("""^Postgraduate Loan""", RegexOption.IGNORE_CASE)
private val TAX_CODE = Regex("""\bCode ([0-9A-Z]+)""")

private fun deductionFigure(label: String): P60Figure? =
    when {
        TAX_LABEL.containsMatchIn(label) -> P60Figure.TAX
        NI_LABEL.containsMatchIn(label) -> P60Figure.NATIONAL_INSURANCE
        STUDENT_LOAN_LABEL.containsMatchIn(label) -> P60Figure.STUDENT_LOAN
        POSTGRADUATE_LOAN_LABEL.containsMatchIn(label) -> P60Figure.POSTGRADUATE_LOAN
        else -> null
    }

private fun taxCodeOf(payslips: List<Payslip>): String =
    payslips
        .sortedByDescending { it.payDate }
        .firstNotNullOfOrNull { payslip ->
            payslip.deductions.firstNotNullOfOrNull { TAX_CODE.find(it.description)?.groupValues?.get(1) }
        }.orEmpty()

private const val TOLERANCE = "1"
