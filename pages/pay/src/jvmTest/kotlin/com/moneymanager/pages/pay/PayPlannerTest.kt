package com.moneymanager.pages.pay

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.queries.PayLineKind
import com.moneymanager.core.queries.PayProblem
import com.moneymanager.core.queries.PayQueries
import com.moneymanager.core.queries.PayRow
import com.moneymanager.core.strategy.TypedPay
import com.moneymanager.core.strategy.TypedPayTotal
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val YEAR = LocalDate(2025, 4, 6)

/** The payslip with a taxable pay: of its own if [own], else so far this year. */
private fun TypedPay.taxable(
    amount: Int,
    own: Boolean,
): TypedPay {
    val total = TypedPayTotal(BigDecimal("-$amount"), "GBP", EMPLOYER, "Taxable pay", if (own) date else YEAR, date)
    return copy(totals = totals + total)
}

/** A P60 of the year that ends on 5 April of [ending], with a tax code. */
private fun p60Of(
    ending: Int,
    code: String,
): TypedPay {
    val end = LocalDate(ending, 4, 5)
    val year = p60(1_000, 100)
    return year.copy(
        date = end,
        totals = year.totals.map { it.copy(from = LocalDate(ending - 1, 4, 6), to = end) },
        details = mapOf("Tax code" to code),
    )
}

private suspend fun PayLedger.rows(): List<PayRow> =
    PayQueries(database)
        .overview(TODAY)
        .jobs
        .single { it.subject == SUBJECT }
        .years
        .flatMap { it.rows }

private suspend fun PayLedger.problems(date: LocalDate): List<PayProblem> =
    rows()
        .filterIsInstance<PayRow.Payslip>()
        .single { it.payslip.date == date }
        .problems

private suspend fun PayLedger.yearFigures(): Map<String, YearFigureRow> =
    assertNotNull(pages.year(SUBJECT, YEAR)).figures.associateBy { it.figure }

private fun PayForm.grossWouldBe(): String? =
    totals
        .single { it.figure == "Gross pay" }
        .wouldBe
        ?.toString()

class PayPlannerTest {
    @Test
    fun `a P60 is checked against the taxable pay that each payslip prints`() =
        payLedger {
            add(payslip(1).taxable(950, own = true), payslip(2).taxable(950, own = true))
            add(p60(1_900, 200))
            assertEquals("Agrees", yearFigures().getValue("Taxable pay").says)
        }

    @Test
    fun `taxable pay that is not printed is worked out from the running totals`() =
        payLedger {
            add(payslip(1).taxable(900, own = false), payslip(2).taxable(1_800, own = false))
            add(p60(1_800, 200))
            assertEquals("Agrees", yearFigures().getValue("Taxable pay").says)
        }

    @Test
    fun `a printed taxable pay comes before what the running totals give`() =
        payLedger {
            add(payslip(1).taxable(1_000, own = false).taxable(950, own = true))
            add(p60(950, 100))
            val figures = yearFigures()
            assertEquals("950.00", figures.getValue("Taxable pay").payslips)
        }

    @Test
    fun `no taxable pay is worked out across a skipped payslip`() =
        payLedger {
            add(payslip(1).taxable(900, own = false), payslip(3).taxable(2_700, own = false))
            add(p60(2_700, 300))
            assertTrue(!yearFigures().getValue("Taxable pay").agrees)
        }

    @Test
    fun `the job paid last comes first`() =
        payLedger {
            add(payslip(1), payslip(2).copy(employer = "Other Limited"))
            val jobs = PayQueries(database).overview(TODAY).jobs
            assertEquals(listOf("Other Limited #7", SUBJECT), jobs.map { it.subject })
        }

    @Test
    fun `a year compares only the figures that a side has`() =
        payLedger {
            paid(1)
            add(p60(1_000, 100))
            assertEquals(setOf("Taxable pay", "Income tax"), yearFigures().keys)
        }

    @Test
    fun `the tax code of a year to fill in is that of the nearest year and the earlier of two`() =
        payLedger {
            add(payslip(1))
            assertNull(pages.fillYear(SUBJECT, LocalDate(2019, 4, 6)))
            add(p60Of(2028, "LATER"), p60Of(2024, "EARLIER"))
            assertEquals("EARLIER", assertNotNull(pages.fillYear(SUBJECT, YEAR)).taxCode)
            add(p60Of(2027, "NEARER"))
            assertEquals("NEARER", assertNotNull(pages.fillYear(SUBJECT, YEAR)).taxCode)
        }

    @Test
    fun `correcting a P60 starts from its own figures and not the sum of the payslips`() =
        payLedger {
            paid(1)
            val filled = assertNotNull(pages.fillYear(SUBJECT, YEAR))
            save(
                pages
                    .save(filled.copy(totals = filled.totals.map { it.copy(amount = if (it.figure == "Gross pay") "3,000" else "300") })),
            )
            val form = pages.correctYear(SUBJECT, YEAR).single()
            assertEquals("3,000.00", form.totals.single { it.figure == "Gross pay" }.amount)
        }

    @Test
    fun `a payslip is started from one that adds up and not from a badly read one`() =
        payLedger {
            add(payslip(1, totals = true), payslip(2, totals = true, taxSoFar = 999))
            val form = assertNotNull(pages.fillPayslip(SUBJECT, payDay(3)))
            assertEquals("Started from 28 April 2025", form.from)
        }

    @Test
    fun `a payslip is started from one of its own tax year`() =
        payLedger {
            add(payslip(1).copy(date = LocalDate(2024, 5, 28)), payslip(2))
            val form = assertNotNull(pages.fillPayslip(SUBJECT, LocalDate(2025, 4, 10)))
            assertEquals("Started from 28 May 2025", form.from)
        }

    @Test
    fun `a period counted past the end of the tax year is left for a person to say`() =
        payLedger {
            add(payslip(12))
            assertEquals("", assertNotNull(pages.fillPayslip(SUBJECT, LocalDate(2026, 4, 2))).period)
        }

    @Test
    fun `totals that a payslip would print count every period since the last one`() =
        payLedger {
            add(payslip(1, totals = true))
            val form = assertNotNull(pages.fillPayslip(SUBJECT, payDay(4)))
            assertEquals("4000", form.grossWouldBe()?.substringBefore('.'))
        }

    @Test
    fun `totals that a payslip would print are worked back from a later one`() =
        payLedger {
            add(payslip(3, totals = true))
            val form = assertNotNull(pages.fillPayslip(SUBJECT, payDay(1)))
            assertEquals("1000", form.grossWouldBe()?.substringBefore('.'))
        }

    @Test
    fun `a payslip that lacks a total which others print is flagged and the next still checks`() =
        payLedger {
            add(payslip(1, totals = true), payslip(2), payslip(3, totals = true))
            assertTrue(problems(payDay(2)).any { it is PayProblem.NoTotals })
            assertEquals(emptyList(), problems(payDay(3)).filter { it is PayProblem.NoTotals || it is PayProblem.TotalsDiffer })
        }

    @Test
    fun `a job whose payslips print no totals is not flagged`() =
        payLedger {
            add(payslip(1), payslip(2))
            assertTrue(rows().filterIsInstance<PayRow.Payslip>().flatMap { it.problems }.none { it is PayProblem.NoTotals })
        }

    @Test
    fun `a gap before the first total printed still explains the difference`() =
        payLedger {
            add(payslip(1), payslip(3, totals = true))
            assertTrue(rows().any { it is PayRow.Missing })
            assertTrue(problems(payDay(3)).none { it is PayProblem.TotalsDiffer })
        }

    @Test
    fun `a payment disagrees with one payslip at most and the nearest day wins`() =
        payLedger {
            val earlier = payDay(1).minus(DatePeriod(days = 1))
            add(payslip(1).copy(date = earlier), payslip(1, gross = 1_100))
            add(listOf(received(payDay(1), 850)))
            assertTrue(problems(payDay(1)).any { it is PayProblem.BankDiffers })
            assertTrue(problems(earlier).none { it is PayProblem.BankDiffers })
        }

    @Test
    fun `a payment that disagrees with a payslip hides no missing one near it`() =
        payLedger {
            add(payslip(1), payslip(3))
            add(listOf(received(payDay(3).minus(DatePeriod(days = 3)), 850)))
            assertTrue(problems(payDay(3)).any { it is PayProblem.BankDiffers })
            assertEquals(1, rows().count { it is PayRow.Missing })
        }

    @Test
    fun `a period that two gaps reach is missing once`() =
        payLedger {
            add(payslip(1), payslip(3).copy(month = 1), payslip(5))
            val holes = rows().filterIsInstance<PayRow.Missing>().map { it.missing.firstDate }
            assertEquals(holes.distinct(), holes)
        }

    @Test
    fun `a payment in another currency is not the net pay`() =
        payLedger {
            add(payslip(1))
            add(listOf(received(payDay(1), 850, currency = "EUR")))
            assertTrue(problems(payDay(1)).none { it is PayProblem.BankDiffers })
        }

    @Test
    fun `what the employer adds cannot be negative`() =
        payLedger {
            add(payslip(1, onTop = 50))
            val form = assertNotNull(pages.fillPayslip(SUBJECT, payDay(2)))
            val negative = form.copy(lines = form.lines.map { if (it.kind == PayLineKind.ON_TOP) it.copy(amount = "-50") else it })
            assertEquals("What the employer adds can't be negative", negative.problem(TODAY))
        }

    @Test
    fun `a refund is added to the pay in where it went so that the shares add up`() =
        payLedger {
            add(payslip(1, refund = 30))
            add(listOf(received(payDay(1), 930)))
            val page =
                assertNotNull(
                    pages.payslip(
                        rows()
                            .filterIsInstance<PayRow.Payslip>()
                            .single()
                            .payslip.transaction,
                    ),
                )
            assertEquals(listOf("930.00", "100.00"), page.shares.map { it.amount.number })
        }

    @Test
    fun `how far the bank is from the net pay follows what is typed`() =
        payLedger {
            paid(1)
            add(listOf(received(payDay(2), 900)))
            val form = assertNotNull(pages.fillPayslip(SUBJECT, payDay(2)))
            assertTrue("which is the net pay" in form.receivedSays)
            val more =
                form.copy(lines = form.lines.map { if (it.description == "Salary") it.copy(amount = "1,010") else it })
            assertTrue("10.00 less than the net pay" in more.receivedSays)
        }

    @Test
    fun `a payslip with no period can still be corrected`() =
        payLedger {
            paid(1)
            val form = assertNotNull(pages.fillPayslip(SUBJECT, payDay(2)))
            save(pages.save(form.copy(period = "")))
            val row = rows().filterIsInstance<PayRow.Payslip>().single { it.payslip.date == payDay(2) }
            assertEquals("", pages.correct(row.payslip.transaction).single().period)
        }

    @Test
    fun `a printed taxable pay that disagrees with the running total is shown in its year`() =
        payLedger {
            add(payslip(1).taxable(1_000, own = false).taxable(950, own = true))
            add(p60(1_000, 100))
            assertTrue(!yearFigures().getValue("Taxable pay").agrees)
        }

    @Test
    fun `a year whose payslips print no totals says so`() =
        payLedger {
            paid(1)
            val verdict = assertNotNull(pages.year(SUBJECT, YEAR)).verdict
            assertEquals("The payslips print no totals so far. There is no P60.", verdict)
        }

    @Test
    fun `a total missing from the first payslip leaves later ones their difference`() =
        payLedger {
            add(payslip(1), payslip(2, totals = true, taxSoFar = 250))
            val months = assertNotNull(pages.year(SUBJECT, YEAR)).months
            assertTrue(months.flatMap { it.cells }.any { it.off.isNotEmpty() })
        }

    @Test
    fun `a month of a year leads to its payslip and a skipped one to filling it in`() =
        payLedger {
            add(payslip(1, totals = true), payslip(3, totals = true))
            val months = assertNotNull(pages.year(SUBJECT, YEAR)).months
            assertEquals(2, months.count { it.transaction != null })
            assertEquals(1, months.count { it.fill != null })
        }
}
