package com.moneymanager.reconciliation

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PayslipPlannerTest {
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val zone = TimeZone.of("Europe/London")
    private val employer = AccountId(1)
    private val payroll = AccountId(2)
    private val hmrc = AccountId(3)
    private val bank = AccountId(4)
    private var nextId = 1L

    private fun gbp(amount: String) = Money.fromDisplayValue(BigDecimal(amount), gbp)

    private fun line(
        employment: String,
        date: LocalDate,
        period: String,
        line: PayslipLine,
        amount: String,
        observations: Int = 1,
    ) = PayslipTransfer(
        transferId = TransferId(nextId++),
        timestamp = date.atStartOfDayIn(zone),
        description = line.value,
        sourceAccountId = if (line == PayslipLine.GROSS || line == PayslipLine.EARNING) employer else payroll,
        sourceAccountName = "",
        targetAccountId =
            when (line) {
                PayslipLine.GROSS, PayslipLine.EARNING -> payroll
                PayslipLine.DEDUCTION -> hmrc
                PayslipLine.NET -> bank
            },
        targetAccountName = "",
        amount = gbp(amount),
        employment = employment,
        line = line,
        period = period,
        excluded = line == PayslipLine.EARNING,
        observationCount = observations,
    )

    private fun payslip(
        date: LocalDate,
        period: String,
        employment: String = "ACME #1",
        netObservations: Int = 2,
    ) = listOf(
        line(employment, date, period, PayslipLine.EARNING, "1000.00"),
        line(employment, date, period, PayslipLine.GROSS, "1000.00"),
        line(employment, date, period, PayslipLine.DEDUCTION, "200.00"),
        line(employment, date, period, PayslipLine.NET, "800.00", netObservations),
    )

    @Test
    fun `a payslip adds up and its net pay is matched when the bank observes it`() {
        val plan = planPayslips(payslip(LocalDate(2024, 6, 28), "Week 12"), zone = zone).single()
        val payslip = plan.payslips.single()
        assertEquals(PayPeriod(2024, PayPeriodKind.WEEK, 12), payslip.period)
        assertEquals(gbp("1000.00"), payslip.gross)
        assertTrue(payslip.imbalance!!.isZero())
        assertTrue(payslip.netMatched)
        assertEquals(0, plan.needsAttention)
    }

    @Test
    fun `a skipped tax period is missing and dated from the payslip before it`() {
        val transfers =
            payslip(LocalDate(2024, 6, 14), "Week 10") +
                payslip(LocalDate(2024, 6, 28), "Week 12") +
                payslip(LocalDate(2024, 7, 5), "Week 13")
        val missing = planPayslips(transfers, zone = zone).single().missing.single()
        assertEquals(PayPeriod(2024, PayPeriodKind.WEEK, 11), missing.period)
        assertEquals(LocalDate(2024, 6, 21), missing.expectedDate)
        assertEquals(LocalDate(2024, 6, 14), missing.previous.payDate)
    }

    @Test
    fun `fortnightly pay is not a gap and tax years are counted apart`() {
        val transfers =
            payslip(LocalDate(2024, 3, 22), "Week 50") +
                payslip(LocalDate(2024, 4, 12), "Week 1") +
                payslip(LocalDate(2024, 4, 26), "Week 3") +
                payslip(LocalDate(2024, 5, 10), "Week 5")
        assertEquals(emptyList(), planPayslips(transfers, zone = zone).single().missing)
    }

    @Test
    fun `a change from weekly to fortnightly pay is not a gap`() {
        val transfers =
            payslip(LocalDate(2024, 6, 14), "Week 10") +
                payslip(LocalDate(2024, 6, 21), "Week 11") +
                payslip(LocalDate(2024, 7, 5), "Week 13") +
                payslip(LocalDate(2024, 7, 19), "Week 15")
        assertEquals(emptyList(), planPayslips(transfers, zone = zone).single().missing)
    }

    @Test
    fun `a refund of a deduction adds up`() {
        val date = LocalDate(2024, 6, 28)
        val refund =
            line(
                "ACME #1",
                date,
                "Week 12",
                PayslipLine.DEDUCTION,
                "50.00",
            ).copy(sourceAccountId = hmrc, targetAccountId = payroll)
        val transfers =
            listOf(
                line("ACME #1", date, "Week 12", PayslipLine.GROSS, "1000.00"),
                line("ACME #1", date, "Week 12", PayslipLine.DEDUCTION, "150.00"),
                refund,
                line("ACME #1", date, "Week 12", PayslipLine.NET, "900.00"),
            )
        assertTrue(
            planPayslips(transfers, zone = zone)
                .single()
                .payslips
                .single()
                .imbalance!!
                .isZero(),
        )
    }

    @Test
    fun `two payslips of one pay day stay apart`() {
        val transfers = payslip(LocalDate(2024, 6, 28), "Week 12") + payslip(LocalDate(2024, 6, 28), "Week 13")
        val payslips = planPayslips(transfers, zone = zone).single().payslips
        assertEquals(listOf(12, 13), payslips.map { it.period?.number })
        payslips.forEach { assertTrue(it.imbalance!!.isZero()) }
    }

    @Test
    fun `monthly gaps count on in months`() {
        val transfers =
            payslip(LocalDate(2026, 5, 29), "Month 2") + payslip(LocalDate(2026, 8, 28), "Month 5") +
                payslip(LocalDate(2026, 9, 30), "Month 6")
        val missing = planPayslips(transfers, zone = zone).single().missing
        assertEquals(listOf(3, 4), missing.map { it.period.number })
        assertEquals(listOf(LocalDate(2026, 6, 29), LocalDate(2026, 7, 29)), missing.map { it.expectedDate })
    }

    @Test
    fun `each employment is planned apart`() {
        val transfers = payslip(LocalDate(2024, 6, 28), "Week 12") + payslip(LocalDate(2024, 6, 28), "Month 3", employment = "GLOBEX #2")
        assertEquals(listOf("ACME #1", "GLOBEX #2"), planPayslips(transfers, zone = zone).map { it.employment })
    }

    @Test
    fun `net pay nobody else records and salary no payslip explains need attention`() {
        val transfers = payslip(LocalDate(2024, 6, 28), "Week 12", netObservations = 1)
        val bonus =
            Transfer(
                id = TransferId(999),
                timestamp = LocalDate(2024, 7, 1).atStartOfDayIn(zone),
                description = "ACME",
                sourceAccountId = employer,
                targetAccountId = bank,
                amount = gbp("300.00"),
            )
        val plan = planPayslips(transfers, salaryPayments = listOf(bonus), zone = zone).single()
        assertEquals(1, plan.unmatchedNetPay.size)
        assertEquals(listOf(bonus), plan.unmatchedSalaryPayments)
        assertEquals(2, plan.needsAttention)
    }
}
