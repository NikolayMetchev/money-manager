package com.moneymanager.ui.screens.payslips

import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.reconciliation.Payslip

/** One employment's payslips of one tax year (as "2024/25"), oldest first, whose running totals were checked. */
internal data class YearTotals(
    val employment: String,
    val taxYear: String,
    val payslips: List<Payslip>,
) {
    val key: String = "$employment|totals|$taxYear"
}

internal fun EmploymentPayslips.yearTotals(): List<YearTotals> =
    payslips
        .groupBy { taxYearOf(it.payDate) }
        .filter { [_, ofYear] -> ofYear.any { it.runningTotals.isNotEmpty() || it.lacksRunningTotals } }
        .map { [taxYear, ofYear] -> YearTotals(employment, taxYear, ofYear.sortedBy { it.payDate }) }
