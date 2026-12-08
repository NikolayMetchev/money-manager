package com.moneymanager.domain.model

/**
 * Which line of a payslip a transfer books, the value of its [WellKnownIds.PAYSLIP_LINE_ATTR_TYPE_NAME] attribute.
 * Gross pay arrives in the employment's payroll account, deductions and the net pay leave it, and the earnings lines
 * are the gross pay's breakdown. The `accumulated-*` lines are the running totals a payslip prints (the tax year to
 * date): shown, never counted.
 */
enum class PayslipLine(
    val value: String,
    /** Whether this is one of the running totals rather than a line of the payslip itself. */
    val accumulation: Boolean = false,
) {
    /** The total earnings: the employer pays them into the payroll account. */
    GROSS("gross"),

    /** One earnings line (salary, bonus, a salary sacrifice's negative line): an excluded breakdown item of [GROSS]. */
    EARNING("earning"),

    /**
     * Expenses paid back with the salary: part of the total earnings printed, so a breakdown item of [GROSS] like an
     * [EARNING], but no pay. The running totals and the P60 leave it out.
     */
    REIMBURSEMENT("reimbursement"),

    /** Tax, National Insurance, a loan repayment or a pension contribution, leaving the payroll account. */
    DEDUCTION("deduction"),

    /** The amount paid into the bank. */
    NET("net"),

    /**
     * The pay HMRC taxes (BlueCove's `Gross Taxable`, which Paxos's ADP calls `Taxable Pay`): the gross pay plus its notional
     * benefits. Shown, never counted.
     */
    GROSS_TAXABLE("gross-taxable"),

    /** What the employer pays into a pension on top of the pay: it goes from the employer, never through the payroll. */
    EMPLOYER_CONTRIBUTION("employer-contribution"),

    /** The gross pay over the tax year, up to and including this payslip. */
    ACCUMULATED_GROSS("accumulated-gross", accumulation = true),

    /**
     * The taxable pay over the tax year, up to and including this payslip. A payslip that prints no taxable pay of its own
     * has it as this less the previous payslip's.
     */
    ACCUMULATED_GROSS_TAXABLE("accumulated-gross-taxable", accumulation = true),

    /** Tax, National Insurance, a loan repayment or a salary sacrifice, over the tax year. */
    ACCUMULATED_DEDUCTION("accumulated-deduction", accumulation = true),

    /** What the employer paid in on top of the pay (a pension, its National Insurance) over the tax year. */
    ACCUMULATED_EMPLOYER_CONTRIBUTION("accumulated-employer-contribution", accumulation = true),
    ;

    companion object {
        /** The line [value] names, or null. */
        fun of(value: String): PayslipLine? = entries.firstOrNull { it.value == value }
    }
}
