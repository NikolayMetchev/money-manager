package com.moneymanager.presenter.pay

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DocumentHintsTest {
    private val jobs = listOf("Example Widgets Limited #4711", "Other Ltd #99120")

    private fun hints(vararg lines: String) = documentHints(lines.toList(), jobs)

    @Test
    fun `a clean payslip gives its kind and pay day and job`() {
        val hints = hints("4711   Mr A Person   Pay Day 28/06/2024", "EXAMPLE WIDGETS LIMITED   Tax Month 3", "Basic Pay   1000.00")
        assertEquals(DocumentKind.PAYSLIP, hints.kind)
        assertEquals(LocalDate(2024, 6, 28), hints.payDay)
        assertNull(hints.taxYear)
        assertEquals("Example Widgets Limited #4711", hints.job)
    }

    @Test
    fun `a pay day with stray spaces and other separators is still read`() {
        assertEquals(LocalDate(2025, 3, 31), hints("Pay Day 3 1/03/2025").payDay)
        assertEquals(LocalDate(2025, 3, 31), hints("Pay Day 31.03.2025").payDay)
    }

    @Test
    fun `the pay day line wins over an earlier date`() {
        assertEquals(LocalDate(2024, 2, 28), hints("Statement printed 01/02/2024", "Pay Day 28/02/2024").payDay)
    }

    @Test
    fun `a pay day label wins over an earlier bare date label`() {
        assertEquals(LocalDate(2024, 2, 28), hints("Period Start Date 01/02/2024", "Pay Day 28/02/2024").payDay)
        assertEquals(LocalDate(2012, 12, 21), hints("EXAMPLE LTD   Date:   21DEC12").payDay)
    }

    @Test
    fun `a payment advice with a two digit year and leading zeros on its number is read`() {
        val hints = hints("Pay Group A   Payment Advice 24/10/14", "Employee No.   004711", "Sort Code: 09-06-40")
        assertEquals(DocumentKind.PAYSLIP, hints.kind)
        assertEquals(LocalDate(2014, 10, 24), hints.payDay)
        assertEquals("Example Widgets Limited #4711", hints.job)
    }

    @Test
    fun `a date with a month name between digits is read`() {
        val hints = hints("EXAMPLE WIDGETS LIMITED   Tax Period: 09", "EXAMPLE WIDGETS LIMITED   Date:   21DEC12")
        assertEquals(DocumentKind.PAYSLIP, hints.kind)
        assertEquals(LocalDate(2012, 12, 21), hints.payDay)
    }

    @Test
    fun `a date that is not a date is ignored`() {
        assertNull(hints("Pay Day 45/13/2024").payDay)
    }

    @Test
    fun `a P60 gives its tax year`() {
        val hints = hints("P60 End of Year Certificate 2024-25", "OTHER LTD", "99120")
        assertEquals(DocumentKind.P60, hints.kind)
        assertEquals(2024, hints.taxYear)
        assertNull(hints.payDay)
        assertEquals("Other Ltd #99120", hints.job)
    }

    @Test
    fun `a P60 tax year is read from its end date when the title is garbled`() {
        val hints = hints("P60 End of Year", "Tax Year to 5 April 2025")
        assertEquals(DocumentKind.P60, hints.kind)
        assertEquals(2024, hints.taxYear)
    }

    @Test
    fun `text that says nothing gives nothing`() {
        assertEquals(DocumentHints(null, null, null, null), hints("lorem ipsum"))
    }

    @Test
    fun `a job is named only when the text points to one`() {
        assertNull(hints("Pay Day 28/06/2024", "EXAMPLE WIDGETS LIMITED and OTHER LTD both appear").job)
    }
}
