package com.moneymanager.csvimporter

import com.moneymanager.pdf.PdfReadStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReadStepTextTest {
    @Test
    fun `the share done only grows through parsing and every way of scanning`() {
        val scans = (1..7).flatMap { attempt -> (1..3).map { PdfReadStep.Scanning(it, 3, attempt, 7) } }
        val done = (listOf(PdfReadStep.Parsing) + scans).map { it.done }
        assertEquals(done.sorted(), done)
        assertTrue(done.all { it >= 0f && it < 1f })
    }

    @Test
    fun `a scan says which page it is on and when it is reading again`() {
        assertEquals("OCR scanning page 2 of 3", PdfReadStep.Scanning(2, 3, 1, 7).says())
        assertEquals("OCR scanning page 1 of 3 again, way 2 of 7", PdfReadStep.Scanning(1, 3, 2, 7).says())
    }
}
