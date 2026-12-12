package com.moneymanager.ui.screens.payslips

import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.reconciliation.MissingPayslip
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.isPaidOn

/**
 * One employment's payslips of one tax year (as "2024/25"), oldest first, whose running totals were checked, with the
 * tax periods skipped between them ([gaps]), each of which can be filled in.
 */
internal data class YearTotals(
    val employment: String,
    val taxYear: String,
    val payslips: List<Payslip>,
    val gaps: List<MissingPayslip> = emptyList(),
) {
    val key: String = "$employment|totals|$taxYear"
}

internal fun EmploymentPayslips.yearTotals(): List<YearTotals> =
    payslips
        .groupBy { taxYearOf(it.payDate) }
        .filter { [_, ofYear] -> ofYear.any { it.runningTotals.isNotEmpty() || it.lacksRunningTotals } }
        .map { [taxYear, ofYear] ->
            YearTotals(
                employment,
                taxYear,
                ofYear.sortedBy { it.payDate },
                // A gap a payslip with no period stands for is that payslip, already a row of its own. Any of the employment's:
                // one paid a few days before 6 April stands for a gap after it.
                gaps
                    .filter { gap -> gap.period.taxYearLabel == taxYear && payslips.none { it.period == null && gap.isPaidOn(it.payDate) } }
                    .sortedBy { it.expectedDate },
            )
        }
