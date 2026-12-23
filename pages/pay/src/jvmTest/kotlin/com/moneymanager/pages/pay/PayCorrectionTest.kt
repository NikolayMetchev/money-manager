package com.moneymanager.pages.pay

import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.readFile
import com.moneymanager.pdf.testing.PdfText
import com.moneymanager.pdf.testing.minimalPdf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class PayCorrectionTest {
    // An invented payslip, drawn one line under another.
    private val pdf =
        minimalPdf(
            *listOf(
                "Employee No. 1234",
                "Pay Day 28/04/2025",
                "Example Limited  Tax Month 1",
                "Earnings   Rate   Amount   Deductions   Amount",
                "Salary   1000.00   Tax   100.00",
                "Total Earnings   1000.00   Total Deductions   100.00",
                "Net Pay   900.00",
            ).flatMapIndexed { index, line ->
                // Each column is drawn apart, as a payroll draws it.
                line.split(Regex(" {2,}")).mapIndexed { column, cell -> PdfText(40 + column * 140, 700 - index * 30, cell) }
            }.toTypedArray(),
        )

    private suspend fun PayLedger.addPdf() {
        val reading = readFile(SourceFile("payslip-202504.pdf", pdf), Instant.parse("2026-12-01T00:00:00Z"))
        add(listOf(assertIs<FileReading.Read>(reading).file))
    }

    private suspend fun PayLedger.only(): PayslipPage {
        val year =
            pages
                .list(emptySet())
                .jobs
                .single()
                .years
                .single()
        val ref = year.all.single { it.name == "month 1" }.ref
        return assertNotNull(pages.payslip(assertIs<PayslipRef>(ref).transaction))
    }

    @Test
    fun `a misread payslip is corrected and can go back to what the PDF says`() =
        payLedger {
            addPdf()
            val read = only()
            assertTrue(read.correctable)
            val form = assertNotNull(pages.correct(read.transaction))
            val changed =
                form.copy(
                    lines = form.lines.map { if (it.description == "Salary") it.copy(amount = "1,100.00") else it },
                )
            assertEquals("1100", changed.gross.toString())
            assertEquals("1000", changed.net.toString())
            save(pages.save(changed))
            val corrected = only()
            assertEquals("1,100.00", corrected.gross?.number)
            assertEquals("1,000.00", corrected.net?.number)
            save(pages.readAsPdfSays(corrected.transaction))
            assertEquals("1,000.00", only().gross?.number)
        }
}
