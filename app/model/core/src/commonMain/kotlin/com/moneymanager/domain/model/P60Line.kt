package com.moneymanager.domain.model

/**
 * Which figure of a P60 a transfer books, the value of its [WellKnownIds.P60_LINE_ATTR_TYPE_NAME] attribute. The
 * pay arrives in the employment's payroll account and every other figure leaves it for HMRC, as on the payslips the
 * P60 totals.
 */
enum class P60Line(
    val value: String,
) {
    /** The taxable pay for the year, from the employer. */
    PAY("pay"),

    /** The income tax deducted. */
    TAX("tax"),

    /** The employee's National Insurance contributions. */
    NATIONAL_INSURANCE("national-insurance"),

    /** Student loan deductions. */
    STUDENT_LOAN("student-loan"),

    /** Postgraduate loan deductions. */
    POSTGRADUATE_LOAN("postgraduate-loan"),
    ;

    companion object {
        /** The figure [value] names, or null. */
        fun of(value: String): P60Line? = entries.firstOrNull { it.value == value }
    }
}
