package com.moneymanager.ui.screens.payslips

import com.moneymanager.domain.model.csv.PdfTextLine
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DocumentHintsTest {
    private val employments = listOf("ACME WIDGETS LIMITED #4711", "OTHER LTD #99120")

    private fun lines(vararg texts: String) = texts.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }

    @Test
    fun `a clean payslip gives its kind and pay day and employment`() {
        val hints =
            documentHints(
                lines("4711   Mr A Person   Pay Day 28/06/2024", "ACME WIDGETS LIMITED   Tax Month 3", "Basic Pay   1000.00"),
                employments,
            )
        assertEquals(DocumentKind.PAYSLIP, hints.kind)
        assertEquals(LocalDate(2024, 6, 28), hints.payDate)
        assertNull(hints.taxYear)
        assertEquals("ACME WIDGETS LIMITED #4711", hints.employment)
    }

    @Test
    fun `an OCR pay day with stray spaces and separators is still read`() {
        val spaced = documentHints(lines("Pay Day 3 1/03/2025"), employments)
        assertEquals(LocalDate(2025, 3, 31), spaced.payDate)
        val dotted = documentHints(lines("Pay Day 31.03.2025"), employments)
        assertEquals(LocalDate(2025, 3, 31), dotted.payDate)
    }

    @Test
    fun `the pay day line wins over an earlier date`() {
        val hints = documentHints(lines("Statement printed 01/02/2024", "Pay Day 28/02/2024"), employments)
        assertEquals(LocalDate(2024, 2, 28), hints.payDate)
    }

    @Test
    fun `a pay day label wins over an earlier bare date label`() {
        val hints = documentHints(lines("Period Start Date 01/02/2024", "Pay Day 28/02/2024"), employments)
        assertEquals(LocalDate(2024, 2, 28), hints.payDate)
        assertEquals(LocalDate(2012, 12, 21), documentHints(lines("ACME LTD   Date:   21DEC12"), employments).payDate)
    }

    @Test
    fun `a payment advice with a two-digit year and leading zeros on its number is read`() {
        val hints =
            documentHints(lines("Pay Group ACME   Payment Advice 24/10/14", "Employee No.   004711", "Sort Code: 09-06-40"), employments)
        assertEquals(DocumentKind.PAYSLIP, hints.kind)
        assertEquals(LocalDate(2014, 10, 24), hints.payDate)
        assertEquals("ACME WIDGETS LIMITED #4711", hints.employment)
    }

    @Test
    fun `a date with a month name between digits is read`() {
        val hints = documentHints(lines("ACME WIDGETS LIMITED   Tax Period: 09", "ACME WIDGETS LIMITED   Date:   21DEC12"), employments)
        assertEquals(DocumentKind.PAYSLIP, hints.kind)
        assertEquals(LocalDate(2012, 12, 21), hints.payDate)
    }

    @Test
    fun `a date that is not a date is ignored`() {
        assertNull(documentHints(lines("Pay Day 45/13/2024"), employments).payDate)
    }

    @Test
    fun `a P60 gives its tax year`() {
        val hints = documentHints(lines("P60 End of Year Certificate 2024-25", "OTHER LTD", "99120"), employments)
        assertEquals(DocumentKind.P60, hints.kind)
        assertEquals(2024, hints.taxYear)
        assertNull(hints.payDate)
        assertEquals("OTHER LTD #99120", hints.employment)
    }

    @Test
    fun `a P60 tax year is read from its end date when the title is garbled`() {
        val hints = documentHints(lines("P60 End of Year", "Tax Year to 5 April 2025"), employments)
        assertEquals(DocumentKind.P60, hints.kind)
        assertEquals(2024, hints.taxYear)
    }

    @Test
    fun `text that says nothing gives nothing`() {
        val hints = documentHints(lines("lorem ipsum"), employments)
        assertNull(hints.kind)
        assertNull(hints.payDate)
        assertNull(hints.taxYear)
        assertNull(hints.employment)
    }

    @Test
    fun `an employment is named only when the text points to one`() {
        assertNull(documentHints(lines("Pay Day 28/06/2024", "ACME WIDGETS LIMITED and OTHER LTD both appear"), employments).employment)
    }
}
