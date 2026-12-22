package com.moneymanager.ui.screens.payslips

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.reconciliation.planPayslips
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ManualEntryPrefillTest {
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val employer = AccountId(1)
    private val payroll = AccountId(2)
    private val hmrc = AccountId(3)
    private val bank = AccountId(4)
    private var nextId = 1L

    private fun line(
        date: LocalDate,
        period: String,
        line: PayslipLine,
        description: String,
        amount: String,
    ) = PayslipTransfer(
        transferId = TransferId(nextId++),
        timestamp = date.atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
        description = description,
        sourceAccountId = if (line == PayslipLine.EARNING || line == PayslipLine.GROSS) employer else payroll,
        sourceAccountName = "",
        targetAccountId =
            when (line) {
                PayslipLine.EARNING, PayslipLine.GROSS -> payroll
                PayslipLine.NET -> bank
                else -> hmrc
            },
        targetAccountName = "",
        amount = Money.fromDisplayValue(BigDecimal(amount), gbp),
        employment = "ACME #1",
        line = line,
        period = period,
        excluded = line == PayslipLine.EARNING,
        observationCount = 2,
    )

    private val wellRead =
        listOf(
            line(LocalDate(2024, 5, 31), "Month 2", PayslipLine.EARNING, "Salary", "3000.00"),
            line(LocalDate(2024, 5, 31), "Month 2", PayslipLine.GROSS, "Gross pay", "3000.00"),
            line(LocalDate(2024, 5, 31), "Month 2", PayslipLine.DEDUCTION, "Tax", "500.00"),
            line(LocalDate(2024, 5, 31), "Month 2", PayslipLine.DEDUCTION, "National Insurance", "200.00"),
            line(LocalDate(2024, 5, 31), "Month 2", PayslipLine.NET, "Net pay", "2300.00"),
        )

    // A scan that read its tax, National Insurance and totals as earnings, and lost its gross pay.
    private val badScan =
        listOf("Salary", "Tax", "Employee's NI", "Employer's NI", "Gross pay", "et Pay").map {
            line(LocalDate(2024, 6, 28), "Month 3", PayslipLine.EARNING, it, "3000.00")
        }

    @Test
    fun `a badly scanned payslip is prefilled from the nearest one that adds up`() {
        val plans = planPayslips(wellRead + badScan)
        val draft = assertNotNull(payslipPrefill(plans, "ACME #1", LocalDate(2024, 6, 28)))
        assertEquals(listOf("Salary"), draft.earnings.map { it.label })
        assertEquals(listOf("Tax", "National Insurance"), draft.deductions.map { it.label })
        assertEquals(LocalDate(2024, 6, 28), draft.payDate)
        assertEquals(3, draft.periodNumber)
    }

    @Test
    fun `with no date the newest payslip that adds up is the start`() {
        val draft = assertNotNull(payslipPrefill(planPayslips(wellRead + badScan), "ACME #1", null))
        assertEquals(LocalDate(2024, 5, 31), draft.payDate)
        assertEquals(listOf("Salary"), draft.earnings.map { it.label })
    }
}
