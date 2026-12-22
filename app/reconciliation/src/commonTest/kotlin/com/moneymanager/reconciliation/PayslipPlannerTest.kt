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
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PayslipPlannerTest {
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val zone = TimeZoneContext.System.get("Europe/London")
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
        sourceAccountId =
            if (line == PayslipLine.GROSS || line == PayslipLine.EARNING ||
                line == PayslipLine.EMPLOYER_CONTRIBUTION
            ) {
                employer
            } else {
                payroll
            },
        sourceAccountName = "",
        targetAccountId =
            when (line) {
                PayslipLine.GROSS, PayslipLine.EARNING, PayslipLine.GROSS_TAXABLE -> payroll
                PayslipLine.DEDUCTION -> hmrc
                PayslipLine.NET -> bank
                PayslipLine.EMPLOYER_CONTRIBUTION -> hmrc
                else -> payroll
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
    fun `net pay the bank dated a day later stays on its payslip`() {
        val day = LocalDate(2026, 9, 29)
        val transfers =
            payslip(day, "Month 6").filterNot { it.line == PayslipLine.NET } +
                line("ACME #1", LocalDate(2026, 9, 30), "Month 6", PayslipLine.NET, "800.00", observations = 2)
        val plan = planPayslips(transfers, zone = zone).single()
        val payslip = plan.payslips.single()
        assertEquals(day, payslip.payDate)
        assertTrue(payslip.imbalance!!.isZero())
        assertTrue(payslip.netMatched)
    }

    @Test
    fun `net lines with no payslip beside them stay apart`() {
        val transfers =
            listOf(
                line("ACME #1", LocalDate(2026, 9, 29), "Month 6", PayslipLine.NET, "800.00", observations = 2),
                line("ACME #1", LocalDate(2026, 9, 30), "Month 6", PayslipLine.NET, "800.00"),
            )
        val plan = planPayslips(transfers, zone = zone).single()
        assertEquals(2, plan.payslips.size)
        assertEquals(1, plan.unmatchedNetPay.size)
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
        assertEquals(LocalDate(2024, 6, 14), missing.basis.payDate)
    }

    @Test
    fun `a payslip whose period was lost fills its pay day and is not missing too`() {
        // Fortnightly pay, and the 21 May scan lost its period: only 7 May is missing.
        val transfers =
            payslip(LocalDate(2021, 4, 23), "Week 4") +
                payslip(LocalDate(2021, 5, 21), "") +
                payslip(LocalDate(2021, 6, 4), "Week 10") +
                payslip(LocalDate(2021, 6, 18), "Week 12")
        val plan = planPayslips(transfers, zone = zone).single()
        assertEquals(listOf(LocalDate(2021, 5, 7)), plan.missing.map { it.expectedDate })
        val scanned = plan.payslips.single { it.period == null }
        assertEquals(PayPeriod(2021, PayPeriodKind.WEEK, 8), plan.periodOf(scanned))
    }

    @Test
    fun `a period two gaps count on to is missing once`() {
        // The February payslip says Month 1 where it is Month 11, so both the gap before June and the one after February
        // count on to the 2013 tax year's Month 2.
        val transfers =
            payslip(LocalDate(2012, 8, 24), "Month 5") +
                payslip(LocalDate(2012, 12, 21), "Month 9") +
                payslip(LocalDate(2013, 6, 25), "Month 3") +
                payslip(LocalDate(2013, 11, 25), "Month 8") +
                payslip(LocalDate(2013, 12, 20), "Month 9") +
                payslip(LocalDate(2014, 2, 25), "Month 1") +
                payslip(LocalDate(2014, 5, 23), "Month 2") +
                payslip(LocalDate(2014, 6, 25), "Month 3")
        val periods = planPayslips(transfers, zone = zone).single().gaps.map { it.period }
        assertEquals(periods.distinct(), periods)
        assertTrue(PayPeriod(2013, PayPeriodKind.MONTH, 2) in periods, "periods $periods")
    }

    @Test
    fun `fortnightly pay is not a gap across a tax year's end`() {
        // Numbered by the fortnight's last week, so the year's last pay day is Week 54 and the next year's first Week 2.
        val transfers =
            payslip(LocalDate(2024, 3, 22), "Week 52") +
                payslip(LocalDate(2024, 4, 5), "Week 54") +
                payslip(LocalDate(2024, 4, 19), "Week 2") +
                payslip(LocalDate(2024, 5, 3), "Week 4")
        assertEquals(emptyList(), planPayslips(transfers, zone = zone).single().missing)
    }

    @Test
    fun `periods skipped across a tax year's end are missing in the year each falls in`() {
        val transfers =
            payslip(LocalDate(2021, 2, 12), "Week 46") +
                payslip(LocalDate(2021, 2, 26), "Week 48") +
                payslip(LocalDate(2021, 5, 7), "Week 6") +
                payslip(LocalDate(2021, 5, 21), "Week 8")
        val missing = planPayslips(transfers, zone = zone).single().missing
        assertEquals(
            listOf(
                PayPeriod(2020, PayPeriodKind.WEEK, 50),
                PayPeriod(2020, PayPeriodKind.WEEK, 52),
                PayPeriod(2021, PayPeriodKind.WEEK, 2),
                PayPeriod(2021, PayPeriodKind.WEEK, 4),
            ),
            missing.map { it.period },
        )
        assertEquals(
            listOf(LocalDate(2021, 3, 12), LocalDate(2021, 3, 26), LocalDate(2021, 4, 9), LocalDate(2021, 4, 23)),
            missing.map { it.expectedDate },
        )
        missing.forEach { assertEquals(LocalDate(2021, 2, 26), it.basis.payDate) }
    }

    @Test
    fun `a salary payment is filled in from the nearest payslip in its own tax period`() {
        val plan =
            planPayslips(
                payslip(LocalDate(2021, 2, 26), "Week 48") + payslip(LocalDate(2021, 3, 12), "Week 50"),
                zone = zone,
            ).single()
        // In the same tax year: counted on from the payslip of that year.
        val sameYear = assertNotNull(plan.fillInOn(LocalDate(2021, 1, 29)))
        assertEquals(PayPeriod(2020, PayPeriodKind.WEEK, 44), sameYear.period)
        assertEquals(LocalDate(2021, 2, 26), sameYear.basis.payDate)
        // A year before any payslip: numbered from 6 April as the employment numbers its weeks (one on).
        val yearBefore = assertNotNull(plan.fillInOn(LocalDate(2020, 3, 27)))
        assertEquals(PayPeriod(2019, PayPeriodKind.WEEK, 52), yearBefore.period)
        assertEquals(LocalDate(2020, 3, 27), yearBefore.expectedDate)
    }

    @Test
    fun `a payslip is filled in from the nearest one that adds up and not from a bad scan`() {
        // A scan that read the tax, the National Insurance and the totals as earnings, and lost its gross pay.
        val badScan =
            listOf("1000.00", "200.00", "80.00", "1000.00", "720.00").map { amount ->
                line("ACME #1", LocalDate(2021, 3, 5), "Week 49", PayslipLine.EARNING, amount)
            } + line("ACME #1", LocalDate(2021, 3, 5), "Week 49", PayslipLine.DEDUCTION, "200.00")
        val plan =
            planPayslips(payslip(LocalDate(2021, 2, 19), "Week 47") + badScan, zone = zone).single()
        val [good, bad] = plan.payslips
        assertTrue(good.addsUp)
        assertFalse(bad.addsUp)

        val fillIn = assertNotNull(plan.fillInOn(LocalDate(2021, 3, 12)))
        assertEquals(LocalDate(2021, 2, 19), fillIn.basis.payDate)
        // Its period still counts on from the nearest payslip, the scan's.
        assertEquals(PayPeriod(2020, PayPeriodKind.WEEK, 50), fillIn.period)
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
    fun `every month skipped between monthly payslips is missing`() {
        // Every other month: still monthly pay, with Months 6 and 8 missing, and so is a run of months.
        val transfers =
            payslip(LocalDate(2012, 8, 24), "Month 5") +
                payslip(LocalDate(2012, 10, 25), "Month 7") +
                payslip(LocalDate(2012, 12, 21), "Month 9") +
                payslip(LocalDate(2013, 2, 25), "Month 11")
        assertEquals(
            listOf(6, 8, 10),
            planPayslips(transfers, zone = zone).single().missing.map { it.period.number },
        )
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
    fun `employments are listed latest paid first`() {
        val transfers =
            payslip(LocalDate(2022, 3, 31), "Month 12") +
                payslip(LocalDate(2025, 6, 30), "Month 3", employment = "GLOBEX #2") +
                payslip(LocalDate(2023, 6, 30), "Month 3", employment = "INITECH #3")
        assertEquals(listOf("GLOBEX #2", "INITECH #3", "ACME #1"), planPayslips(transfers, zone = zone).map { it.employment })
    }

    @Test
    fun `net pay nobody else records and salary no payslip explains need attention`() {
        val transfers = payslip(LocalDate(2024, 6, 28), "Week 12", netObservations = 1)
        val bonus =
            Transfer(
                id = TransferId(999),
                timestamp = LocalDate(2024, 7, 12).atStartOfDayIn(zone),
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

    @Test
    fun `a skipped period the bank paid is listed once as its salary payment`() {
        val transfers =
            payslip(LocalDate(2021, 5, 21), "Week 7") +
                payslip(LocalDate(2021, 6, 18), "Week 11") +
                payslip(LocalDate(2021, 7, 2), "Week 13")
        // Fortnightly pay skips week 9, due on 2021-06-04, and the bank received its pay a day late.
        val paid =
            Transfer(
                id = TransferId(999),
                timestamp = LocalDate(2021, 6, 5).atStartOfDayIn(zone),
                description = "ACME",
                sourceAccountId = employer,
                targetAccountId = bank,
                amount = gbp("800.00"),
            )
        val plan = planPayslips(transfers, salaryPayments = listOf(paid), zone = zone).single()
        assertEquals(listOf(paid), plan.unmatchedSalaryPayments)
        assertEquals(emptyList(), plan.missing)
        assertEquals(1, plan.needsAttention)
    }

    private fun payment(date: LocalDate) =
        Transfer(
            id = TransferId(999),
            timestamp = date.atStartOfDayIn(zone),
            description = "ACME",
            sourceAccountId = employer,
            targetAccountId = bank,
            amount = gbp("810.00"),
        )

    @Test
    fun `a payment that disagrees with the unmatched net pay is one entry with a mismatch`() {
        val transfers = payslip(LocalDate(2026, 4, 9), "Month 1", netObservations = 1)
        val paid = payment(LocalDate(2026, 4, 9))

        val plan = planPayslips(transfers, salaryPayments = listOf(paid), zone = zone).single()

        assertEquals(paid, plan.payslips.single().mismatchedPayment)
        assertEquals(emptyList(), plan.unmatchedSalaryPayments)
        assertEquals(1, plan.needsAttention)
    }

    @Test
    fun `a payslip with no net pay line takes the payment of its day`() {
        val transfers = payslip(LocalDate(2026, 4, 9), "Month 1", netObservations = 1).filter { it.line != PayslipLine.NET }
        val paid = payment(LocalDate(2026, 4, 9))

        val plan = planPayslips(transfers, salaryPayments = listOf(paid), zone = zone).single()

        assertEquals(paid, plan.payslips.single().mismatchedPayment)
        assertEquals(emptyList(), plan.unmatchedSalaryPayments)
        assertEquals(1, plan.needsAttention)
    }

    @Test
    fun `each payment mismatches at most one payslip and the nearest day wins`() {
        val transfers =
            payslip(LocalDate(2026, 4, 9), "Month 1", netObservations = 1) +
                payslip(LocalDate(2026, 4, 10), "Month 2", netObservations = 1)
        val paid = payment(LocalDate(2026, 4, 10))

        val plan = planPayslips(transfers, salaryPayments = listOf(paid), zone = zone).single()

        assertEquals(null, plan.payslips.first { it.payDate == LocalDate(2026, 4, 9) }.mismatchedPayment)
        assertEquals(paid, plan.payslips.first { it.payDate == LocalDate(2026, 4, 10) }.mismatchedPayment)
    }

    @Test
    fun `a matched payslip has no mismatch and a far payment stays apart`() {
        val matched = payslip(LocalDate(2026, 4, 9), "Month 1")
        val far = payment(LocalDate(2026, 4, 20))

        val plan = planPayslips(matched, salaryPayments = listOf(far), zone = zone).single()

        assertEquals(null, plan.payslips.single().mismatchedPayment)
        assertEquals(listOf(far), plan.unmatchedSalaryPayments)
    }

    @Test
    fun `a payment paired with a payslip does not hide a skipped period near it`() {
        val transfers =
            payslip(LocalDate(2024, 6, 14), "Week 10") +
                payslip(LocalDate(2024, 6, 26), "Week 12", netObservations = 1) +
                payslip(LocalDate(2024, 7, 5), "Week 13")
        val paid = payment(LocalDate(2024, 6, 24))

        val plan = planPayslips(transfers, salaryPayments = listOf(paid), zone = zone).single()

        assertEquals(paid, plan.payslips.single { it.period?.number == 12 }.mismatchedPayment)
        assertEquals(listOf(11), plan.missing.map { it.period.number })
    }

    private fun withAccumulation(
        date: LocalDate,
        period: String,
        accumulated: String,
        printed: String? = null,
    ) = payslip(date, period) +
        line("ACME #1", date, period, PayslipLine.ACCUMULATED_GROSS_TAXABLE, accumulated) +
        listOfNotNull(printed?.let { line("ACME #1", date, period, PayslipLine.GROSS_TAXABLE, it) })

    private fun plan(vararg lines: List<PayslipTransfer>) = planPayslips(lines.toList().flatten(), zone = zone).single().payslips

    @Test
    fun `a payslip with no printed taxable pay has it calculated from the running totals`() {
        val payslips =
            plan(
                withAccumulation(LocalDate(2025, 4, 30), "Month 1", "1100.00"),
                withAccumulation(LocalDate(2025, 5, 30), "Month 2", "2300.00"),
            )
        assertEquals(listOf(gbp("1100.00"), gbp("1200.00")), payslips.map { it.taxable })
        assertTrue(payslips.all { it.runningTotalBreaks.isEmpty() })
    }

    @Test
    fun `a printed taxable pay takes precedence over the calculated one`() {
        val payslips =
            plan(
                withAccumulation(LocalDate(2025, 4, 30), "Month 1", "1100.00", printed = "1100.00"),
                withAccumulation(LocalDate(2025, 5, 30), "Month 2", "2300.00", printed = "1200.00"),
            )
        assertEquals(gbp("1200.00"), payslips.last().taxable)
        assertEquals(null, payslips.last().calculatedGrossTaxable)
        assertEquals(0, planPayslips(listOf(payslips).flatMap { it.flatMap { p -> p.lines } }, zone = zone).single().needsAttention)
    }

    @Test
    fun `a printed taxable pay that disagrees with the running totals is flagged`() {
        val plan =
            planPayslips(
                withAccumulation(LocalDate(2025, 4, 30), "Month 1", "1100.00", printed = "1100.00") +
                    withAccumulation(LocalDate(2025, 5, 30), "Month 2", "2300.00", printed = "1150.00"),
                zone = zone,
            ).single()
        val broken =
            plan.payslips
                .last()
                .runningTotalBreaks
                .single()
        assertEquals(PayslipFigure.TAXABLE_PAY, broken.key.figure)
        assertEquals(gbp("2250.00") to gbp("2300.00"), broken.expected to broken.printed)
        assertEquals(1, plan.needsAttention)
    }

    @Test
    fun `no taxable pay is calculated across a skipped period`() {
        val payslips =
            plan(
                withAccumulation(LocalDate(2025, 4, 30), "Month 1", "1100.00"),
                withAccumulation(LocalDate(2025, 6, 30), "Month 3", "3500.00"),
                withAccumulation(LocalDate(2025, 7, 30), "Month 4", "4600.00"),
                withAccumulation(LocalDate(2025, 8, 30), "Month 5", "5700.00"),
            )
        assertEquals(listOf(gbp("1100.00"), null, gbp("1100.00"), gbp("1100.00")), payslips.map { it.taxable })
    }

    @Test
    fun `running totals that fall are flagged`() {
        val payslips =
            plan(
                withAccumulation(LocalDate(2025, 4, 30), "Month 1", "1100.00"),
                withAccumulation(LocalDate(2025, 5, 30), "Month 2", "1000.00"),
            )
        assertEquals(
            gbp("-100.00"),
            payslips
                .last()
                .runningTotalBreaks
                .single()
                .difference,
        )
    }

    @Test
    fun `a payslip with no gross or net pay line finds its payroll from the way its earnings go`() {
        val date = LocalDate(2021, 5, 21)
        val payslip = Payslip("ACME #1", date, null, listOf(line("ACME #1", date, "", PayslipLine.EARNING, "1000.00")))
        assertEquals(payroll, payslip.payroll)
    }

    @Test
    fun `a tax and its refund take the payroll from the employment's other payslips`() {
        val date = LocalDate(2021, 5, 21)
        val tax = line("ACME #1", date, "", PayslipLine.DEDUCTION, "200.00")
        val refund =
            line("ACME #1", date, "", PayslipLine.DEDUCTION, "300.00").copy(sourceAccountId = hmrc, targetAccountId = payroll)
        val plan = planPayslips(payslip(LocalDate(2021, 4, 23), "Week 4") + listOf(refund, tax), zone = zone).single()
        assertEquals(payroll, plan.payslips.single { it.payDate == date }.payroll)
    }

    @Test
    fun `a tax and its refund alone name no payroll in either order`() {
        // Nothing tells which way is usual, so the lines are shown as printed rather than signed from a guess.
        val date = LocalDate(2021, 5, 21)
        val tax = line("ACME #1", date, "", PayslipLine.DEDUCTION, "200.00")
        val refund =
            line("ACME #1", date, "", PayslipLine.DEDUCTION, "200.00").copy(sourceAccountId = hmrc, targetAccountId = payroll)
        assertEquals(null, Payslip("ACME #1", date, null, listOf(refund, tax)).payroll)
        assertEquals(null, Payslip("ACME #1", date, null, listOf(tax, refund)).payroll)
    }

    @Test
    fun `a payment in another currency shows no difference from the net pay`() {
        val date = LocalDate(2024, 6, 28)
        val eur =
            Currency(id = CurrencyId(2), code = "EUR", name = "Euro", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
        val payment =
            Transfer(
                id = TransferId(999),
                timestamp = date.atStartOfDayIn(zone),
                description = "ACME",
                sourceAccountId = employer,
                targetAccountId = bank,
                amount = Money.fromDisplayValue(BigDecimal("900.00"), eur),
            )
        val payslip = planPayslips(payslip(date, "Week 12", netObservations = 1), zone = zone).single().payslips.single()
        assertEquals(null, payslip.copy(mismatchedPayment = payment).netDifference)
        assertEquals(gbp("-10.00"), payslip.copy(mismatchedPayment = payment.copy(amount = gbp("790.00"))).netDifference)
    }

    @Test
    fun `a period counted on past the tax year is left for a person to say`() {
        // Month 12 paid early on 31 March, then a payslip that lost its period on 5 April, still the same tax year: Month 13
        // names no period, and the month its pay day falls in is the March payslip's.
        val transfers = payslip(LocalDate(2024, 3, 31), "Month 12") + payslip(LocalDate(2024, 4, 5), "")
        val plan = planPayslips(transfers, zone = zone).single()
        val period = plan.periodOf(plan.payslips.single { it.period == null })
        assertEquals(PayPeriod(2023, PayPeriodKind.MONTH, PayPeriod.UNKNOWN), period)
        assertEquals("Month ?", period.toString())
    }
}
