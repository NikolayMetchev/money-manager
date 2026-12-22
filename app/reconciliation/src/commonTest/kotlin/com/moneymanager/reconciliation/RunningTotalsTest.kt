package com.moneymanager.reconciliation

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.TransferId
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RunningTotalsTest {
    private val zone = TimeZoneContext.System.get("Europe/London")
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val employer = AccountId(1)
    private val payroll = AccountId(2)
    private val other = AccountId(3)
    private var nextId = 1L

    private fun gbp(amount: String) = Money.fromDisplayValue(BigDecimal(amount), gbp)

    private fun line(
        month: Int,
        line: PayslipLine,
        description: String,
        amount: String,
        source: AccountId = payroll,
        target: AccountId = other,
    ) = PayslipTransfer(
        transferId = TransferId(nextId++),
        timestamp = LocalDate(2025, month + 3, 28).atStartOfDayIn(zone),
        description = description,
        sourceAccountId = source,
        sourceAccountName = "",
        targetAccountId = target,
        targetAccountName = "",
        amount = gbp(amount),
        employment = "ACME #1",
        line = line,
        period = "Month $month",
        excluded = false,
        observationCount = 2,
    )

    private fun total(
        month: Int,
        label: String,
        amount: String,
        kind: PayslipLine = PayslipLine.ACCUMULATED_DEDUCTION,
    ) = line(month, kind, "Year to date $label", amount, source = employer, target = payroll)

    // £1000 gross and £200 tax a month.
    private fun month(month: Int) =
        listOf(
            line(month, PayslipLine.GROSS, "Gross pay", "1000.00", source = employer, target = payroll),
            line(month, PayslipLine.DEDUCTION, "Tax (Code 1257L)", "200.00"),
            line(month, PayslipLine.NET, "Net pay", "800.00"),
        )

    private fun month(
        month: Int,
        grossToDate: String,
        taxToDate: String,
    ) = month(month) +
        total(month, "Gross Pay", grossToDate, PayslipLine.ACCUMULATED_GROSS) +
        total(month, "PAYE Tax", taxToDate)

    private fun plan(vararg lines: List<PayslipTransfer>) = planPayslips(lines.toList().flatten(), zone = zone).single()

    @Test
    fun `running totals that add up are not flagged`() {
        val plan = plan(month(1, "1000.00", "200.00"), month(2, "2000.00", "400.00"))
        assertEquals(0, plan.needsAttention)
        assertTrue(plan.payslips.all { payslip -> payslip.runningTotals.size == 2 && payslip.runningTotals.none { it.isBreak } })
    }

    @Test
    fun `a wrong total breaks once and the later totals carry the difference`() {
        val plan =
            plan(
                month(1, "1000.00", "200.00"),
                month(2, "2000.00", "500.00"),
                month(3, "3000.00", "700.00"),
            )
        val breaks = plan.payslips.map { it.runningTotalBreaks }
        assertEquals(listOf(0, 1, 0), breaks.map { it.size })
        assertEquals(gbp("100.00"), breaks[1].single().difference)
        assertEquals(
            gbp("100.00"),
            plan.payslips[2]
                .runningTotals
                .last()
                .carried,
        )
        assertEquals(1, plan.needsAttention)
    }

    @Test
    fun `the first period of the tax year starts from nothing`() {
        val plan = plan(month(1, "1000.00", "250.00"))
        assertEquals(
            gbp("50.00"),
            plan.payslips
                .single()
                .runningTotalBreaks
                .single()
                .difference,
        )
    }

    @Test
    fun `a year imported part way through starts from its first totals`() {
        val plan = plan(month(5, "9000.00", "1800.00"), month(6, "10000.00", "2000.00"))
        assertEquals(0, plan.needsAttention)
    }

    @Test
    fun `a break after a missing payslip is shown but not counted`() {
        val plan =
            plan(
                month(1, "1000.00", "200.00"),
                month(2, "2000.00", "400.00"),
                month(4, "4000.00", "800.00"),
                month(5, "5000.00", "1000.00"),
            )
        val april = plan.payslips[2]
        assertTrue(april.runningTotals.all { it.isBreak && it.afterGap?.period?.number == 3 })
        assertTrue(april.runningTotalBreaks.isEmpty())
        assertEquals(1, plan.needsAttention)
    }

    @Test
    fun `a gap before the first total printed still explains the difference`() {
        val plan = plan(month(1), month(2), month(4, "4000.00", "800.00"))
        val april = plan.payslips[2]
        assertTrue(april.runningTotals.all { it.afterGap?.period?.number == 3 })
        assertTrue(april.runningTotalBreaks.isEmpty())
    }

    @Test
    fun `the totals expected of a later missing payslip include the periods before it`() {
        val plan =
            plan(
                month(1, "1000.00", "200.00"),
                month(2, "2000.00", "400.00"),
                month(5, "5000.00", "1000.00"),
                month(6, "6000.00", "1200.00"),
            )
        assertEquals(
            listOf(listOf(gbp("3000.00"), gbp("600.00")), listOf(gbp("4000.00"), gbp("800.00"))),
            plan.missing.sortedBy { it.expectedDate }.map { missing -> plan.expectedRunningTotals(missing).map { it.second } },
        )
    }

    @Test
    fun `a new tax year starts its totals again`() {
        val march =
            month(8, "50000.00", "9000.00").map {
                it.copy(period = "Month 12", timestamp = LocalDate(2026, 3, 28).atStartOfDayIn(zone))
            }
        val april = month(1, "1000.00", "200.00").map { it.copy(timestamp = LocalDate(2026, 4, 28).atStartOfDayIn(zone)) }
        val newYear = plan(march, april).payslips.single { it.payDate == LocalDate(2026, 4, 28) }
        assertTrue(newYear.runningTotals.all { it.carried == gbp("0.00") && !it.isBreak })
    }

    @Test
    fun `a payslip with no running totals is flagged and the next still checks`() {
        val plan = plan(month(1, "1000.00", "200.00"), month(2), month(3, "3000.00", "600.00"))
        val second = plan.payslips[1]
        assertTrue(second.lacksRunningTotals)
        assertEquals(listOf(gbp("2000.00"), gbp("400.00")), second.missingRunningTotals.map { it.expected })
        assertTrue(plan.payslips[2].runningTotalBreaks.isEmpty())
        assertEquals(1, plan.needsAttention)
    }

    @Test
    fun `a payslip lacking one of the running totals is flagged`() {
        val plan =
            plan(
                month(1, "1000.00", "200.00"),
                month(2) + total(2, "Gross Pay", "2000.00", PayslipLine.ACCUMULATED_GROSS),
            )
        val second = plan.payslips[1]
        assertEquals(listOf(PayslipFigure.TAX), second.missingRunningTotals.map { it.key.figure })
        assertEquals(1, plan.needsAttention)
    }

    @Test
    fun `an employment that prints no running totals is not flagged`() {
        assertEquals(0, plan(month(1), month(2)).needsAttention)
    }

    @Test
    fun `a salary sacrifice and a refund add up by their labels and direction`() {
        fun lines(
            month: Int,
            tax: PayslipTransfer,
            sacrificed: String,
            taxToDate: String,
        ) = listOf(
            line(month, PayslipLine.EARNING, "SS-Royal London Employee", "100.00", source = employer, target = other),
            line(month, PayslipLine.GROSS, "Gross pay", "1000.00", source = employer, target = payroll),
            tax,
            total(month, "SS-Royal London Employee", sacrificed),
            total(month, "Tax", taxToDate),
        )
        val plan =
            plan(
                lines(1, line(1, PayslipLine.DEDUCTION, "Tax", "200.00"), "100.00", "200.00"),
                lines(2, line(2, PayslipLine.DEDUCTION, "Tax", "50.00", source = other, target = payroll), "200.00", "150.00"),
            )
        assertEquals(0, plan.needsAttention)
    }

    @Test
    fun `reimbursed expenses are not part of the gross pay to date`() {
        val expenses =
            listOf(
                line(2, PayslipLine.REIMBURSEMENT, "General Expenses", "50.00", source = employer, target = payroll),
                line(2, PayslipLine.GROSS, "Gross pay", "1050.00", source = employer, target = payroll),
                total(2, "Gross Pay", "2000.00", PayslipLine.ACCUMULATED_GROSS),
            )
        val plan = plan(month(1) + total(1, "Gross Pay", "1000.00", PayslipLine.ACCUMULATED_GROSS), expenses)
        assertEquals(0, plan.needsAttention)
        assertEquals(gbp("1000.00"), plan.payslips.last().pay)
    }

    @Test
    fun `a salary sacrifice renamed part way through the year is one running total`() {
        fun lines(
            month: Int,
            name: String,
            toDate: String,
        ) = listOf(
            line(month, PayslipLine.EARNING, name, "100.00", source = employer, target = other),
            line(month, PayslipLine.GROSS, "Gross pay", "1000.00", source = employer, target = payroll),
            total(month, name, toDate),
        )
        val plan =
            plan(
                lines(1, "Salary Exchange - Royal London", "100.00"),
                lines(2, "SS-Royal London Employee", "200.00"),
            )
        assertEquals(0, plan.needsAttention)
        assertEquals(
            1,
            plan.payslips
                .last()
                .runningTotals.size,
        )
    }

    @Test
    fun `labels name their figures however a payroll spells them`() {
        assertEquals(PayslipFigure.TAX, figureOf("PAYE Tax"))
        assertEquals(PayslipFigure.EMPLOYEE_NI, figureOf("NIC"))
        assertEquals(PayslipFigure.EMPLOYEE_NI, figureOf("Employee's NI"))
        assertEquals(PayslipFigure.EMPLOYER_NI, figureOf("Employer's NI"))
        assertEquals(PayslipFigure.EMPLOYER_NI, figureOf("Employer NI (Category A)"))
        assertEquals(PayslipFigure.EMPLOYER_PENSION, figureOf("ER-Royal London Employer"))
        assertEquals(PayslipFigure.PENSION_SACRIFICE, figureOf("SS-Royal London Employee"))
        assertEquals(PayslipFigure.PENSION_SACRIFICE, figureOf("Salary Exchange - Royal London"))
    }

    @Test
    fun `a payslip before the first total printed is expected to print that total less the periods since`() {
        // Whole payslips, whose earnings make their gross pay.
        fun whole(
            month: Int,
            grossToDate: String,
            taxToDate: String,
        ) = month(month, grossToDate, taxToDate) + line(month, PayslipLine.EARNING, "Salary", "1000.00", employer, payroll)
        // A scan that read its tax and gross pay as earnings: the nearest whole payslip stands in for it.
        val badScan =
            listOf("200.00", "1000.00").map { line(3, PayslipLine.EARNING, "Misread", it, employer, payroll) }
        val plan = plan(badScan, whole(4, "4000.00", "800.00"), whole(5, "5000.00", "1000.00"))
        val missing = checkNotNull(plan.fillInOn(LocalDate(2025, 5, 28)))
        assertEquals(2, missing.period.number)
        assertEquals(
            listOf("Gross Pay" to gbp("2000.00"), "PAYE Tax" to gbp("400.00")),
            plan.expectedRunningTotals(missing),
        )
    }

    @Test
    fun `periods before the first payslip imported are counted when working back`() {
        val plan = plan(month(5, "5000.00", "1000.00"), month(6, "6000.00", "1200.00"))
        val missing = checkNotNull(plan.fillInOn(LocalDate(2025, 5, 28)))
        assertEquals(2, missing.period.number)
        // Months 3 and 4 are neither imported nor gaps between imported payslips, but still part of Month 5's totals.
        assertEquals(
            listOf("Gross Pay" to gbp("2000.00"), "PAYE Tax" to gbp("400.00")),
            plan.expectedRunningTotals(missing),
        )
    }

    @Test
    fun `monthly pay counts every month when working back from a later total`() {
        // Months 5 and 7 alone are monthly pay with Month 6 missing, so Month 2 is three months of pay before Month 5.
        val plan = plan(month(5, "5000.00", "1000.00"), month(7, "7000.00", "1400.00"))
        val missing = checkNotNull(plan.fillInOn(LocalDate(2025, 5, 28)))
        assertEquals(2, missing.period.number)
        assertEquals(
            listOf("Gross Pay" to gbp("2000.00"), "PAYE Tax" to gbp("400.00")),
            plan.expectedRunningTotals(missing),
        )
    }

    @Test
    fun `a month in a run of skipped months adds on every month before it`() {
        val plan = plan(month(5, "5000.00", "1000.00"), month(9, "9000.00", "1800.00"))
        val missing = plan.missing.single { it.period.number == 7 }
        assertEquals(
            listOf("Gross Pay" to gbp("7000.00"), "PAYE Tax" to gbp("1400.00")),
            plan.expectedRunningTotals(missing),
        )
    }

    @Test
    fun `periods after the last payslip imported are counted when adding on`() {
        val plan = plan(month(1, "1000.00", "200.00"), month(2, "2000.00", "400.00"))
        val missing = checkNotNull(plan.fillInOn(LocalDate(2025, 8, 28)))
        assertEquals(5, missing.period.number)
        assertEquals(
            listOf("Gross Pay" to gbp("5000.00"), "PAYE Tax" to gbp("1000.00")),
            plan.expectedRunningTotals(missing),
        )
    }

    @Test
    fun `a filled in payslip is expected to print the previous totals plus its own figures`() {
        val plan =
            plan(
                month(1, "1000.00", "200.00"),
                month(2, "2000.00", "400.00"),
                month(4, "4000.00", "800.00"),
                month(5, "5000.00", "1000.00"),
            )
        assertEquals(
            listOf("Gross Pay" to gbp("3000.00"), "PAYE Tax" to gbp("600.00")),
            plan.expectedRunningTotals(plan.missing.single()),
        )
    }
}
