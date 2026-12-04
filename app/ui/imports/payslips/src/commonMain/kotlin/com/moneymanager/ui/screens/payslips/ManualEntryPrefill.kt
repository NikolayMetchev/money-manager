package com.moneymanager.ui.screens.payslips

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkP60Strategies.ManualP60
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.reconciliation.EmploymentP60s
import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.reconciliation.fillInOn
import kotlinx.datetime.LocalDate

/**
 * The payslip to start from for [employment]'s pay day [date]: the payslip already imported for that day, else the
 * nearest one's lines on [date] (`fillInOn`). With no [date], the employment's newest numbered payslip. Null when the
 * employment has no payslip to start from.
 */
internal fun payslipPrefill(
    plans: List<EmploymentPayslips>,
    employment: String,
    date: LocalDate?,
): ManualPayslip? {
    val plan = plans.firstOrNull { it.employment == employment } ?: return null
    if (date == null) {
        return plan.payslips
            .filter { it.period != null }
            .maxByOrNull { it.payDate }
            ?.let(::draftOf)
    }
    return plan.payslips.firstOrNull { it.payDate == date }?.let(::draftOf) ?: plan.fillInOn(date)?.let(::draftFrom)
}

/**
 * The P60 to start from for [employment]'s tax year [taxYear]: the P60 already imported for it, else its payslips'
 * sums with the tax code and National Insurance letter and bands of the nearest year's P60 (`draftFor`).
 */
internal fun p60Prefill(
    plans: List<EmploymentP60s>,
    employment: String,
    taxYear: Int,
): ManualP60? {
    val plan = plans.firstOrNull { it.employment == employment } ?: return null
    return plan.years.firstOrNull { it.taxYear == taxYear }?.let(::draftOf) ?: plan.draftFor(taxYear)?.let(::draftFrom)
}

/** A payslip with nothing known: one earning and the two deductions every payslip has, all zero. */
internal fun blankPayslip(
    employment: String?,
    date: LocalDate?,
): ManualPayslip {
    val [employer, employeeNumber] = splitEmployment(employment.orEmpty())
    return ManualPayslip(
        employer = employer,
        employeeNumber = employeeNumber,
        payDate = date ?: LocalDate(DEFAULT_YEAR, 1, 1),
        periodKind = "Month",
        periodNumber = 1,
        earnings = listOf(ManualItem("Basic Pay", BigDecimal.ZERO)),
        deductions = listOf(ManualItem("Tax", BigDecimal.ZERO), ManualItem("National Insurance", BigDecimal.ZERO)),
    )
}

/** A P60 with nothing known but its employment and tax year. */
internal fun blankP60(
    employment: String?,
    taxYear: Int?,
): ManualP60 {
    val [employer, employeeNumber] = splitEmployment(employment.orEmpty())
    return ManualP60(
        employer = employer,
        employeeNumber = employeeNumber,
        taxYear = taxYear ?: DEFAULT_YEAR,
        taxCode = "",
        niLetter = "A",
        niBands = Triple(0L, 0L, 0L),
        pay = BigDecimal.ZERO,
        tax = BigDecimal.ZERO,
        employeeNi = BigDecimal.ZERO,
        studentLoan = BigDecimal.ZERO,
        postgraduateLoan = BigDecimal.ZERO,
    )
}

private const val DEFAULT_YEAR = 2024
