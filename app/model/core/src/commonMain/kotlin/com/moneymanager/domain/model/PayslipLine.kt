package com.moneymanager.domain.model

/**
 * Which line of a payslip a transfer books, the value of its [WellKnownIds.PAYSLIP_LINE_ATTR_TYPE_NAME] attribute.
 * Gross pay arrives in the employment's payroll account, deductions and the net pay leave it, and the earnings lines
 * are the gross pay's breakdown.
 */
enum class PayslipLine(
    val value: String,
) {
    /** The total earnings: the employer pays them into the payroll account. */
    GROSS("gross"),

    /** One earnings line (salary, bonus, a salary sacrifice's negative line): an excluded breakdown item of [GROSS]. */
    EARNING("earning"),

    /** Tax, National Insurance, a loan repayment or a pension contribution, leaving the payroll account. */
    DEDUCTION("deduction"),

    /** The amount paid into the bank. */
    NET("net"),
    ;

    companion object {
        /** The line [value] names, or null. */
        fun of(value: String): PayslipLine? = entries.firstOrNull { it.value == value }
    }
}
