package com.moneymanager.reconciliation

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.P60Line
import com.moneymanager.domain.model.P60Transfer
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.TransferId
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class P60PlannerTest {
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val zone = TimeZoneContext.System.get("Europe/London")
    private val employer = AccountId(1)
    private val payroll = AccountId(2)
    private val hmrc = AccountId(3)
    private val bank = AccountId(4)
    private var nextId = 1L
    private val employment = "ACME #1"

    private fun gbp(amount: String) = Money.fromDisplayValue(BigDecimal(amount), gbp)

    private fun payslipLine(
        date: LocalDate,
        period: Int,
        line: PayslipLine,
        description: String,
        amount: String,
    ) = PayslipTransfer(
        transferId = TransferId(nextId++),
        timestamp = date.atStartOfDayIn(zone),
        description = description,
        sourceAccountId = if (line == PayslipLine.GROSS) employer else payroll,
        sourceAccountName = "",
        targetAccountId =
            when (line) {
                PayslipLine.GROSS -> payroll
                PayslipLine.DEDUCTION -> hmrc
                else -> bank
            },
        targetAccountName = "",
        amount = gbp(amount),
        employment = employment,
        line = line,
        period = "Month $period",
        excluded = false,
        observationCount = 2,
    )

    // A month: £5,000 gross, £1,000 tax, £400 National Insurance, £3,600 net.
    private fun month(
        date: LocalDate,
        period: Int,
    ) = listOf(
        payslipLine(date, period, PayslipLine.GROSS, "Gross pay", "5000.00"),
        payslipLine(date, period, PayslipLine.DEDUCTION, "Tax (Code 1257L M1)", "1000.00"),
        payslipLine(date, period, PayslipLine.DEDUCTION, "NI (Category A)", "400.00"),
        payslipLine(date, period, PayslipLine.NET, "Net pay", "3600.00"),
    )

    private fun p60(
        line: P60Line,
        amount: String,
        year: Int = 2024,
    ) = P60Transfer(
        transferId = TransferId(nextId++),
        timestamp = LocalDate(year + 1, 4, 5).atStartOfDayIn(zone),
        description = line.value,
        sourceAccountId = payroll,
        sourceAccountName = "",
        targetAccountId = hmrc,
        targetAccountName = "",
        amount = gbp(amount),
        employment = employment,
        taxYear = year,
        line = line,
        taxCode = "1257L",
        niLetter = "A",
        niBands = "6396/6000/36000",
    )

    // Twelve months from April 2024: £60,000 pay, £12,000 tax, £4,800 National Insurance.
    private val year2024 =
        (0 until 12).flatMap { index ->
            val date = LocalDate(2024 + (3 + index) / 12, (3 + index) % 12 + 1, 28)
            month(date, index + 1)
        }

    private fun plan(
        p60: List<P60Transfer>,
        payslips: List<PayslipTransfer>,
    ) = planP60s(p60, planPayslips(payslips, zone = zone)).single().years

    @Test
    fun `a P60 that equals its payslips matches`() {
        val year =
            plan(
                listOf(p60(P60Line.PAY, "60000.00"), p60(P60Line.TAX, "12000.00"), p60(P60Line.NATIONAL_INSURANCE, "4800.00")),
                year2024,
            ).single()
        assertEquals(P60Status.MATCHES, year.status)
        assertEquals(listOf(P60Figure.PAY, P60Figure.TAX, P60Figure.NATIONAL_INSURANCE), year.figures.map { it.figure })
        assertEquals(gbp("12000.00"), year.figures.first { it.figure == P60Figure.TAX }.payslips)
        assertEquals("1257L", year.taxCode)
        assertEquals(12, year.payslips.size)
    }

    @Test
    fun `a pound of rounding still matches`() {
        val year =
            plan(
                listOf(p60(P60Line.PAY, "60000.60"), p60(P60Line.TAX, "11999.50"), p60(P60Line.NATIONAL_INSURANCE, "4800.00")),
                year2024,
            ).single()
        assertEquals(P60Status.MATCHES, year.status)
    }

    // A payrolled benefit (`*Payrolled Medical`) is taxable but never paid: the gross leaves it out, the P60's pay counts it.
    private val withPayrolledBenefit =
        listOf(p60(P60Line.PAY, "66598.56"), p60(P60Line.TAX, "12000.00"), p60(P60Line.NATIONAL_INSURANCE, "4800.00"))

    @Test
    fun `the P60 pay is checked against the taxable pay each payslip prints`() {
        val taxable =
            year2024.filter { it.line == PayslipLine.GROSS }.map { gross ->
                payslipLine(
                    gross.timestamp.toLocalDateTime(zone).date,
                    gross.period.removePrefix("Month ").toInt(),
                    PayslipLine.GROSS_TAXABLE,
                    "Taxable pay",
                    "5549.88",
                )
            }
        val year = plan(withPayrolledBenefit, year2024 + taxable).single()
        assertEquals(P60Status.MATCHES, year.status)
        assertEquals(gbp("66598.56"), year.figures.first { it.figure == P60Figure.PAY }.payslips)
    }

    @Test
    fun `the P60 pay is checked against the taxable pay the running totals give`() {
        val accumulated =
            year2024.filter { it.line == PayslipLine.GROSS }.mapIndexed { index, gross ->
                payslipLine(
                    gross.timestamp.toLocalDateTime(zone).date,
                    index + 1,
                    PayslipLine.ACCUMULATED_GROSS_TAXABLE,
                    "Year to date Taxable Pay",
                    (BigDecimal("5549.88") * BigDecimal(index + 1)).toString(),
                )
            }
        val year = plan(withPayrolledBenefit, year2024 + accumulated).single()
        assertEquals(P60Status.MATCHES, year.status)
    }

    @Test
    fun `a figure that differs is reported with its difference`() {
        val year =
            plan(
                listOf(p60(P60Line.PAY, "60000.00"), p60(P60Line.TAX, "12500.00"), p60(P60Line.NATIONAL_INSURANCE, "4800.00")),
                year2024,
            ).single()
        assertEquals(P60Status.DIFFERS, year.status)
        val tax = year.figures.first { it.figure == P60Figure.TAX }
        assertEquals(gbp("500.00"), tax.difference)
        assertTrue(year.figures.first { it.figure == P60Figure.PAY }.agrees)
    }

    @Test
    fun `a missing payslip shows as the shortfall and its period is listed`() {
        val withoutJune = year2024.filterNot { it.period == "Month 3" }
        val year =
            plan(
                listOf(p60(P60Line.PAY, "60000.00"), p60(P60Line.TAX, "12000.00"), p60(P60Line.NATIONAL_INSURANCE, "4800.00")),
                withoutJune,
            ).single()
        assertEquals(P60Status.DIFFERS, year.status)
        assertEquals(gbp("5000.00"), year.figures.first { it.figure == P60Figure.PAY }.difference)
        assertEquals(listOf(3), year.missing.map { it.period.number })
    }

    @Test
    fun `a P60 with no payslips and payslips with no P60 are listed`() {
        val onlyP60 = plan(listOf(p60(P60Line.PAY, "60000.00")), emptyList()).single()
        assertEquals(P60Status.NO_PAYSLIPS, onlyP60.status)
        assertNull(onlyP60.figures.single().payslips)

        val onlyPayslips = plan(emptyList(), year2024).single()
        assertEquals(P60Status.NO_P60, onlyPayslips.status)
        val draft = onlyPayslips.suggested()
        assertEquals(gbp("60000.00"), draft.figures.getValue(P60Figure.PAY))
        assertEquals(gbp("12000.00"), draft.figures.getValue(P60Figure.TAX))
        assertEquals(gbp("4800.00"), draft.figures.getValue(P60Figure.NATIONAL_INSURANCE))
        assertEquals("1257L", draft.taxCode)
    }

    @Test
    fun `the most recent employment comes first and its years oldest first`() {
        val p60s =
            listOf(
                p60(P60Line.PAY, "1.00", 2003).copy(employment = "Alpha #1"),
                p60(P60Line.PAY, "1.00", 2020).copy(employment = "Zulu #2"),
                p60(P60Line.PAY, "1.00", 2019).copy(employment = "Zulu #2"),
                p60(P60Line.PAY, "1.00", 2010).copy(employment = "Mike #3"),
            )
        val plans = planP60s(p60s, emptyList())
        assertEquals(listOf("Zulu #2", "Mike #3", "Alpha #1"), plans.map { it.employment })
        assertEquals(listOf(2019, 2020), plans.first().years.map { it.taxYear })
    }

    @Test
    fun `payslips either side of 6 April belong to different tax years`() {
        val years =
            plan(
                emptyList(),
                month(LocalDate(2025, 4, 5), 12) + month(LocalDate(2025, 4, 28), 1),
            )
        assertEquals(listOf(2024, 2025), years.map { it.taxYear })
    }

    @Test
    fun `a loan is checked only when either side has one`() {
        val withLoan =
            plan(
                listOf(p60(P60Line.PAY, "60000.00"), p60(P60Line.STUDENT_LOAN, "1200.00")),
                year2024,
            ).single()
        assertTrue(withLoan.figures.any { it.figure == P60Figure.STUDENT_LOAN })
        assertEquals(P60Status.DIFFERS, withLoan.status)

        val without = plan(listOf(p60(P60Line.PAY, "60000.00")), year2024).single()
        assertTrue(without.figures.none { it.figure == P60Figure.STUDENT_LOAN })
    }

    private fun employment(
        p60: List<P60Transfer>,
        payslips: List<PayslipTransfer>,
    ) = planP60s(p60, planPayslips(payslips, zone = zone)).single()

    @Test
    fun `a year with payslips only starts from them and borrows the nearest P60 codes`() {
        val draft =
            employment(listOf(p60(P60Line.PAY, "60000.00")), month(LocalDate(2025, 4, 28), 1)).draftFor(2025)!!

        assertEquals(gbp("5000.00"), draft.figures.getValue(P60Figure.PAY))
        assertEquals("1257L", draft.taxCode)
        assertEquals("A", draft.niLetter)
        assertEquals("6396/6000/36000", draft.niBands)
    }

    @Test
    fun `a year nothing is known about starts blank but with the nearest P60 codes`() {
        val draft = employment(listOf(p60(P60Line.PAY, "60000.00")), emptyList()).draftFor(2026)!!

        assertTrue(draft.figures.isEmpty())
        assertEquals("1257L", draft.taxCode)
        assertEquals("6396/6000/36000", draft.niBands)
    }

    @Test
    fun `the nearer P60 wins and the earlier one breaks a tie`() {
        val older = p60(P60Line.PAY, "1.00", year = 2022).copy(taxCode = "OLD")
        val newer = p60(P60Line.PAY, "1.00").copy(taxCode = "NEW")
        assertEquals("NEW", employment(listOf(older, newer), emptyList()).draftFor(2025)!!.taxCode)
        assertEquals("OLD", employment(listOf(older, newer), emptyList()).draftFor(2023)!!.taxCode)
    }

    @Test
    fun `with no P60 to learn from and no year there is no draft`() {
        assertNull(employment(emptyList(), year2024).draftFor(2030))
    }

    @Test
    fun `the years own P60 figures win over what its payslips add up to`() {
        val draft = employment(listOf(p60(P60Line.PAY, "70000.00")), year2024).draftFor(2024)!!

        assertEquals(gbp("70000.00"), draft.figures.getValue(P60Figure.PAY))
    }
}
