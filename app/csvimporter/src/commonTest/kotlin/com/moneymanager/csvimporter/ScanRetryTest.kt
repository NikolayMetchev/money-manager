package com.moneymanager.csvimporter

import com.moneymanager.importengineapi.PdfMethod
import com.moneymanager.importengineapi.PdfPageContent
import com.moneymanager.importengineapi.PdfTextLine
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanRetryTest {
    private val strategy =
        StrategyJson.read(
            """{ "name": "Slip", "recognise": { "kind": "pdf", "columns": ["employer", "employee", "payDate"] },
                 "text": [
                   { "then": { "capture": "^Employer (?<employer>\\w+)$", "row": "every" } },
                   { "then": { "capture": "^Employee (?<employee>\\d+)$", "row": "every" } },
                   { "then": { "capture": "^Paid (?<payDate>\\d+)$", "row": "every" } }
                 ],
                 "rules": [] }""",
        )

    private fun sheet(vararg lines: String) =
        strategy.pdfSheet(listOf(PdfPageContent(PdfMethod.OCR, null, lines.map { PdfTextLine(it) })), "scan.pdf")

    @Test
    fun `a scan with all or nearly all a strategy asks for is worth reading again`() {
        assertTrue(strategy.couldFit(sheet("Employer Acme", "Employee 7", "Paid 1")))
        assertTrue(strategy.couldFit(sheet("Employer Acme", "Employee 7")))
    }

    @Test
    fun `a scan with little of what a strategy asks for is not`() {
        assertFalse(strategy.couldFit(sheet("Employer Acme")))
        assertFalse(strategy.couldFit(sheet("Dear Sir")))
    }
}
