package com.moneymanager.presenter.pay

import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.query.PayLineKind
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PayPagesTest {
    private suspend fun PayLedger.year(): PayYearItems =
        pages
            .list(emptySet())
            .jobs
            .single()
            .years
            .single()

    private suspend fun PayLedger.problems(): List<Pair<String, String>> = year().toCheck.map { it.name to it.problem }

    private suspend fun PayLedger.slip(month: Int): PayslipPage {
        val row = year().all.single { it.name == "month $month" }
        return assertNotNull(pages.payslip(assertIs<PayslipRef>(row.ref).transaction))
    }

    @Test
    fun `a payslip adds up and shows that the bank received its net pay`() =
        payLedger {
            paid(1)
            val page = slip(1)
            assertEquals("1,000.00", page.gross?.number)
            assertEquals("100.00", page.deducted?.number)
            assertEquals("900.00", page.net?.number)
            assertEquals("Into Current, 28 April 2025", page.received)
            assertEquals(listOf(Standing.AGREES), page.verdicts.map { it.standing })
            assertEquals(emptyList(), problems())
        }

    @Test
    fun `net pay that the bank dated a day later stays on its payslip`() =
        payLedger {
            add(payslip(1))
            add(listOf(received(payDay(1).plus(1, DateTimeUnit.DAY), 900)))
            assertEquals("Into Current, 29 April 2025", slip(1).received)
            assertEquals(emptyList(), problems())
        }

    @Test
    fun `net pay that no bank has and salary that no payslip explains need attention`() =
        payLedger {
            add(payslip(1))
            add(listOf(received(payDay(3), 900)))
            assertEquals(setOf("month 1" to "Not at the bank", "" to "Paid, and no payslip"), problems().toSet())
        }

    @Test
    fun `a payment that disagrees with the net pay is one payslip with a mismatch`() =
        payLedger {
            add(payslip(1))
            add(listOf(received(payDay(1), 920)))
            assertEquals(listOf("month 1" to "20.00 more at the bank"), problems())
        }

    @Test
    fun `a payment far from the pay day stays apart`() =
        payLedger {
            paid(1)
            add(listOf(received(payDay(3), 920)))
            assertEquals(listOf("" to "Paid, and no payslip"), problems())
        }

    @Test
    fun `a missing month that the bank paid is one row and is filled in from the payslip before it`() =
        payLedger {
            paid(1, 3)
            add(listOf(received(payDay(2), 900)))
            assertEquals(listOf("month 2" to "Missing"), problems())
            val missing = assertNotNull(pages.missing(SUBJECT, payDay(2)))
            assertNotNull(missing.payment)
            val form = pages.fillPayslip(SUBJECT, payDay(2))
            assertEquals("Started from 28 April 2025", form.from)
            assertEquals("2", form.period)
            assertEquals("", form.problem(TODAY))
            assertTrue(form.takeReceived)
            save(pages.save(form))
            assertEquals(emptyList(), problems())
            assertEquals("Into Current, 28 May 2025", slip(2).received)
        }

    @Test
    fun `a salary payment with no payslip is filled in on its pay day`() =
        payLedger {
            paid(1)
            add(listOf(received(payDay(2), 900)))
            val row = year().toCheck.single()
            val paid = assertIs<PaidWithoutRef>(row.ref)
            assertNotNull(pages.paidWithout(paid.subject, paid.transaction))
            val form = pages.fillPayslip(SUBJECT, payDay(2))
            assertTrue(form.takeReceived)
            save(pages.save(form))
            assertEquals(emptyList(), problems())
        }

    @Test
    fun `saying there was none closes the missing month`() =
        payLedger {
            paid(1, 3)
            val missing = assertNotNull(assertNotNull(pages.missing(SUBJECT, payDay(2))).missing)
            save(pages.noPayslip(missing))
            assertEquals(emptyList(), problems())
        }

    @Test
    fun `a form that does not add up cannot be saved and says why`() =
        payLedger {
            paid(1, 3)
            val form = pages.fillPayslip(SUBJECT, payDay(2))
            val empty = form.copy(lines = emptyList())
            assertEquals("A payslip needs a line", empty.problem(TODAY))
            assertIs<SaveOutcome.Refused>(pages.save(empty))
            val more = form.copy(lines = form.lines.map { if (it.kind == PayLineKind.DEDUCTION) it.copy(amount = "2,000") else it })
            assertEquals("The deductions are more than the pay", more.problem(TODAY))
        }

    @Test
    fun `a refund of a deduction is added to the pay`() =
        payLedger {
            add(payslip(1, refund = 30))
            add(listOf(received(payDay(1), 930)))
            val page = slip(1)
            assertEquals("930.00", page.net?.number)
            assertEquals(listOf("refund"), page.earnings.filter { it.note == "refund" }.map { it.note })
            assertEquals(emptyList(), problems())
        }

    @Test
    fun `what the employer adds is listed apart from the pay`() =
        payLedger {
            add(payslip(1, onTop = 80))
            val page = slip(1)
            assertEquals(listOf("80.00"), page.onTop.map { it.amount.number })
            assertEquals("1,000.00", page.gross?.number)
        }

    @Test
    fun `a total that stops adding up is shown on its payslip and in the year`() =
        payLedger {
            add(payslip(1, totals = true), payslip(2, totals = true, taxSoFar = 230), payslip(3, totals = true, taxSoFar = 330))
            val page = slip(2)
            assertEquals(listOf(false), page.soFar.filter { it.figure == "Income tax" }.map { it.agrees })
            assertTrue(page.verdicts.any { "stop adding up" in it.says })
            val year = assertNotNull(pages.year(SUBJECT, year().ref.start))
            assertEquals(listOf(true), year.months.map { month -> month.cells.any { it.marked } }.filter { it })
        }

    @Test
    fun `a filled payslip offers each total as what it would be and takes them only when asked`() =
        payLedger {
            add(payslip(1, totals = true), payslip(3, totals = true))
            val form = pages.fillPayslip(SUBJECT, payDay(2))
            assertEquals(listOf("", ""), form.totals.map { it.amount })
            assertEquals(mapOf("Gross pay" to "2000", "Income tax" to "200"), form.totals.associate { it.figure to it.wouldBe.toString() })
            val taken = form.takingWouldBe()
            assertEquals(listOf("2,000.00", "200.00"), taken.totals.map { it.amount })
            save(pages.save(taken))
            assertEquals(emptyList(), problems().filter { it.second != "Not at the bank" })
        }

    @Test
    fun `a P60 that differs from its payslips is flagged with its figures`() =
        payLedger {
            paid(1, 2)
            add(p60(pay = 2_000, tax = 230))
            assertEquals(listOf("P60" to "Tax differs"), problems())
            val year = assertNotNull(pages.year(SUBJECT, year().ref.start))
            assertEquals("P60 has 30.00 more", year.figures.single { it.figure == "Income tax" }.says)
            assertEquals("Agrees", year.figures.single { it.figure == "Taxable pay" }.says)
            assertTrue(year.figures.none { it.document.isEmpty() && it.says == "Agrees" })
            assertEquals("Income tax differs. Everything else agrees.", year.verdict)
            assertNull(year.fill)
        }

    @Test
    fun `a P60 with no payslips is listed with nothing to check it against`() =
        payLedger {
            add(p60(pay = 2_000, tax = 200))
            val year = assertNotNull(pages.year(SUBJECT, year().ref.start))
            assertEquals("There are no payslips to check this against", year.verdict)
            assertEquals(Standing.NOT_CHECKED, year.standing)
        }

    @Test
    fun `a year with payslips and no P60 is filled in from them with the tax code before`() =
        payLedger {
            paid(1, 2)
            val start = year().ref.start
            val form = assertNotNull(pages.fillYear(SUBJECT, start))
            assertEquals(mapOf("Gross pay" to "2000", "Income tax" to "200"), form.totals.associate { it.figure to it.wouldBe.toString() })
            assertEquals("Type at least one figure", form.problem(TODAY))
            save(pages.save(form.takingWouldBe().copy(taxCode = "1257L")))
            val year = assertNotNull(pages.year(SUBJECT, start))
            assertEquals("Everything agrees.", year.verdict)
            assertTrue("tax code 1257L" in year.facts)
        }

    @Test
    fun `two payslips of one period with one net pay are asked about`() =
        payLedger {
            add(payslip(1))
            add(payslip(1, onTop = 10))
            assertTrue(year().toCheck.all { "Twice?" in it.problem })
        }

    @Test
    fun `saying a payment is not the net pay and that it is`() =
        payLedger {
            paid(1)
            val page = slip(1)
            save(pages.netPay(page.record, assertNotNull(page.bankRecord), false))
            val apart = slip(1)
            assertEquals("", apart.received)
            val choice = apart.possible.single { it.right }
            save(pages.netPay(apart.record, choice.record, true))
            assertEquals("Into Current, 28 April 2025", slip(1).received)
        }

    @Test
    fun `a typed page of the form is read back as the payslip that was filled in`() =
        payLedger {
            paid(1, 3)
            val form = pages.fillPayslip(SUBJECT, payDay(2))
            val page = form.typedPage(TODAY)
            assertTrue("employer | $EMPLOYER" in page)
            assertTrue("month | 2" in page)
            assertTrue("line | HMRC | GBP | 100 | Income tax | Tax" in page)
        }

    @Test
    fun `restoring a missing annual document explains why it cannot be read`() =
        payLedger {
            val outcome = pages.readYearAsPdfSays("Unknown employer", payDay(1))
            assertEquals("There is no document any more", assertIs<SaveOutcome.Refused>(outcome).reason)
        }
}
