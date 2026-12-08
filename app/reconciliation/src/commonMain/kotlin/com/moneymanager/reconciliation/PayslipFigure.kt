package com.moneymanager.reconciliation

import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer

/** A figure payslips name in more than one way: what a line or a running total is of. */
enum class PayslipFigure {
    GROSS_PAY,
    TAXABLE_PAY,
    TAX,
    EMPLOYEE_NI,
    STUDENT_LOAN,
    POSTGRADUATE_LOAN,
    EMPLOYER_NI,
    EMPLOYER_PENSION,

    /** A salary sacrifice into a pension: one figure per provider (see [sacrificeProvider]). */
    PENSION_SACRIFICE,
}

// How a payroll names a salary sacrifice, and it may rename one part way through a tax year.
private const val SACRIFICE_PREFIX = """SS-|Salary +(?:Exchange|Sacrifice)\b"""

/** The provider a salary sacrifice's [label] names (`royal london`), blank when it names none. */
internal fun sacrificeProvider(label: String): String =
    label
        .trim()
        .replace(Regex("^(?:$SACRIFICE_PREFIX)[ -]*", RegexOption.IGNORE_CASE), "")
        .replace(Regex(""" +Employee$""", RegexOption.IGNORE_CASE), "")
        .lowercase()

private val FIGURE_LABELS =
    listOf(
        PayslipFigure.TAX to """PAYE\b|(?:Income +)?Tax\b""",
        PayslipFigure.EMPLOYEE_NI to """(?:Employee'?s? +)?(?:NIC?\b|N\.I\.|National Insurance)|NI[A-Z]?EE\b""",
        PayslipFigure.STUDENT_LOAN to "Student Loan",
        PayslipFigure.POSTGRADUATE_LOAN to "Postgraduate Loan",
        PayslipFigure.EMPLOYER_NI to """Employer'?s?'? +(?:NIC?\b|National Insurance)""",
        PayslipFigure.EMPLOYER_PENSION to """ER-|ER +Pension\b|Employer'?s?'? .*Pension\b""",
        PayslipFigure.PENSION_SACRIFICE to SACRIFICE_PREFIX,
    ).map { [figure, pattern] -> figure to Regex("^(?:$pattern)", RegexOption.IGNORE_CASE) }

/** The figure [label] names, or null for one with no name of its own (a benefit, an AVC). */
fun figureOf(label: String): PayslipFigure? = FIGURE_LABELS.firstOrNull { [_, pattern] -> pattern.containsMatchIn(label) }?.first

/** What a deduction takes from the pay: negative when it is paid back into the [Payslip.payroll] account (a refund). */
internal fun Payslip.deducted(line: PayslipTransfer): Money = if (line.targetAccountId == payroll) -line.amount else line.amount

/** What an earnings line adds to the gross pay: negative when it doesn't arrive in the payroll (a salary sacrifice). */
internal fun Payslip.earned(line: PayslipTransfer): Money = if (line.targetAccountId == payroll) line.amount else -line.amount

/** What the employer paid in with [line]: negative when it comes back to the employer. */
internal fun Payslip.contributed(line: PayslipTransfer): Money {
    val employer =
        lines
            .firstOrNull { it.line == PayslipLine.GROSS || it.line?.accumulation == true }
            ?.sourceAccountId
    return if (line.targetAccountId == employer) -line.amount else line.amount
}
