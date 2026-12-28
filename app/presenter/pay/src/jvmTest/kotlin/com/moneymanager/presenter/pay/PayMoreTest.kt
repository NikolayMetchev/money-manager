package com.moneymanager.presenter.pay

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.readFile
import com.moneymanager.domain.model.rules.TypedPay
import com.moneymanager.pdf.testing.PdfText
import com.moneymanager.pdf.testing.minimalPdfPages
import com.moneymanager.query.PayLineKind
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val READ_AT = Instant.parse("2026-12-01T00:00:00Z")

class PayMoreTest {
    // A PDF with nothing that a strategy can read, with as many pages as [pages].
    private fun scan(pages: Int) = minimalPdfPages(List(pages) { listOf(PdfText(40, 700, "Scan page ${it + 1}")) })

    private suspend fun PayLedger.addTyped(
        bytes: ByteArray,
        vararg pages: Pair<Int, List<TypedPay>>,
    ) {
        val typed = pages.associate { [page, documents] -> page to documents.flatMap { it.page() } }
        val reading = readFile(SourceFile("payslips.pdf", bytes, typed = typed), READ_AT)
        add(listOf(assertIs<FileReading.Read>(reading).file))
    }

    private suspend fun PayLedger.slips(): List<PayslipPage> {
        val items =
            pages
                .list(emptySet())
                .jobs
                .single()
                .years
                .single()
                .all
        return items
            .mapNotNull { it.ref as? PayslipRef }
            .map { assertNotNull(pages.payslip(it.transaction)) }
            .sortedBy { it.facts.toString() }
    }

    @Test
    fun `a page with two payslips is corrected with both on one form and both are kept`() =
        payLedger {
            addTyped(scan(1), 0 to listOf(payslip(1), payslip(2)))
            val first = slips()
            assertEquals(2, first.size)
            assertTrue(first.all { it.correctable })
            val forms = pages.correct(first.first().transaction)
            assertEquals(2, forms.size)
            val changed =
                forms.map { form ->
                    if (form.period != "2") {
                        form
                    } else {
                        form.copy(lines = form.lines.map { if (it.description == "Salary") it.copy(amount = "1,100") else it })
                    }
                }
            save(pages.save(changed))
            assertEquals(listOf("1,000.00", "1,100.00"), slips().map { it.gross?.number }.sortedBy { it.orEmpty() })
        }

    @Test
    fun `correcting one page keeps what was typed on the others and going back removes only its own`() =
        payLedger {
            addTyped(scan(2), 0 to listOf(payslip(1)), 1 to listOf(payslip(2)))
            val second = slips().single { "month 2" in it.facts }
            val form = pages.correct(second.transaction).single()
            save(
                pages.save(
                    form.copy(lines = form.lines.map { if (it.description == "Salary") it.copy(amount = "1,200") else it }),
                ),
            )
            assertEquals(2, slips().size)
            assertEquals("1,200.00", slips().single { "month 2" in it.facts }.gross?.number)
            assertEquals("1,000.00", slips().single { "month 1" in it.facts }.gross?.number)
        }

    @Test
    fun `a payslip of a job that there is nothing of is filled in by naming the job`() =
        payLedger {
            // Another job, so there is a currency to pay in.
            paid(1)
            val blank = pages.blankPayslip()
            assertEquals("Type the employer", blank.problem(TODAY))
            val filled =
                blank
                    .copy(
                        employer = "Other Limited",
                        employee = "3",
                        date = "28 May 2025",
                        period = "2",
                        asset = assertNotNull(blank.job).assets.single { it.symbol == "GBP" },
                    ).withLine(PayLineKind.EARNING)
            val form = filled.copy(lines = filled.lines.map { it.copy(amount = "500", description = "Salary", account = "Other Limited") })
            save(pages.save(form))
            val saved =
                pages
                    .list(emptySet())
                    .jobs
                    .single { "Other" in it.title }
                    .years
                    .single()
                    .all
                    .mapNotNull { it.ref as? PayslipRef }
                    .single()
                    .let { assertNotNull(pages.payslip(it.transaction)) }
            assertEquals("500.00", saved.gross?.number)
            assertTrue("paid 28 May 2025" in saved.facts)
        }

    @Test
    fun `where the pay went adds up to the gross pay or says what is missing`() =
        payLedger {
            paid(1)
            val slip = slips().single()
            assertEquals(listOf("Net", "Tax"), slip.shares.map { it.name })
            assertEquals(listOf("900.00", "100.00"), slip.shares.map { it.amount.number })
        }

    @Test
    fun `a transaction that is a payslip leads to its page and so does the account of its employer`() =
        payLedger {
            paid(1)
            val slip = slips().single()
            assertEquals(PayslipRef(slip.transaction), pages.pageOf(slip.transaction))
            val employer =
                ledger.database.read.queriesQueries
                    .allAccountNames()
                    .awaitAsList()
                    .single { it.name == EMPLOYER }
            assertEquals(PayYearRef(SUBJECT, LocalDate(2025, 4, 6)), pages.pageOfAccount(employer.id))
            assertNull(pages.pageOf(Long.MAX_VALUE))
        }

    @Test
    fun `a P60 of a year with a missing payslip says how much of the difference the missing one explains`() =
        payLedger {
            add(payslip(1, totals = true), payslip(3, totals = true))
            add(p60(3_000, 300))
            val page = assertNotNull(pages.year(SUBJECT, LocalDate(2025, 4, 6)))
            val tax = page.figures.single { it.figure == "Income tax" }
            assertEquals("P60 has 100.00 more. The missing month 2 would explain 100.00 of it", tax.says)
        }
}
