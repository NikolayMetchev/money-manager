package com.moneymanager.presenter.pay

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.keptFile
import com.moneymanager.importer.keep
import com.moneymanager.pdf.testing.PdfText
import com.moneymanager.pdf.testing.minimalPdf
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.query.PayLineKind
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.SourceState
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** An invented scan that no strategy reads, of which each line can still be made out. */
private fun unreadable(vararg lines: String) =
    minimalPdf(*lines.mapIndexed { index, line -> PdfText(40, 700 - index * 30, line) }.toTypedArray())

private val SCAN = unreadable("Payslip   Example Limited", "Pay Day 28/05/2025", "S4lary   1O00.O0")

private val P60_SCAN = unreadable("P60 End of Year Certificate 2025-26", "Example Limited")

class FromFileTest {
    private suspend fun PayLedger.kept(
        bytes: ByteArray,
        name: String = "scan.pdf",
    ): Long {
        database.keep(listOf(keptFile(SourceFile(name, bytes), Instant.parse("2026-12-01T00:00:00Z"))))
        return SourceQueries(database)
            .listing()
            .sources
            .single { it.name == name }
            .id
    }

    private suspend fun PayLedger.state(source: Long) = SourceQueries(database).overview(source)?.source?.state

    private suspend fun PayLedger.payslips() =
        pages
            .list(emptySet())
            .jobs
            .flatMap { it.years }
            .flatMap { it.all }
            .filter { it.ref is PayslipRef }

    private suspend fun PayLedger.secondMonth(): PayslipPage {
        val ref = assertIs<PayslipRef>(payslips().single { it.name == "month 2" }.ref)
        return assertNotNull(pages.payslip(ref.transaction))
    }

    @Test
    fun `a scan that nothing reads starts from its job and day and the payslip before it`() =
        payLedger {
            paid(1)
            val form = assertNotNull(pages.fromFile(kept(SCAN)))
            assertEquals("Type this payslip", form.title)
            assertEquals(false, form.document)
            assertEquals(SUBJECT, form.subject)
            assertEquals("28 May 2025", form.date)
            assertEquals("2", form.period)
            assertEquals(listOf("Salary"), form.lines.filter { it.kind == PayLineKind.EARNING }.map { it.description })
            assertEquals("900", form.net.toString())
            assertEquals("scan.pdf", form.fromFile?.name)
        }

    @Test
    fun `without a day the newest payslip is the start and no day is made up`() =
        payLedger {
            paid(1, 2)
            val form = assertNotNull(pages.fromFile(kept(unreadable("Payslip   Example Limited"))))
            assertEquals("", form.date)
            assertEquals("", form.period)
            assertEquals(listOf("Salary"), form.lines.filter { it.kind == PayLineKind.EARNING }.map { it.description })
            assertEquals("Type the pay day", form.problem(TODAY))
        }

    @Test
    fun `choosing a job starts the form from its payslips`() =
        payLedger {
            paid(1)
            val source = kept(unreadable("s0mething   28/05/2025"))
            val blank = assertNotNull(pages.fromFile(source))
            assertEquals("", blank.subject)
            assertTrue(blank.lines.isEmpty())
            assertNotNull(blank.job)
            val jobs = blank.fromFile?.jobs.orEmpty()
            assertEquals(listOf(SUBJECT), jobs.map { it.subject })
            val chosen = assertNotNull(pages.fromFile(source, FileChoice(job = SUBJECT)))
            assertEquals(SUBJECT, chosen.subject)
            assertEquals("28 May 2025", chosen.date)
            assertTrue(chosen.lines.isNotEmpty())
        }

    @Test
    fun `what is typed is saved against the file and can be typed again`() =
        payLedger {
            paid(1)
            add(listOf(received(payDay(2), 900)))
            val source = kept(SCAN)
            save(pages.save(assertNotNull(pages.fromFile(source))))
            assertEquals(SourceState.IN_USE, state(source))
            assertEquals(
                1,
                database.read.filesQueries
                    .filesToReadAgain(with_kept = 1L)
                    .awaitAsList()
                    .count { it.source_id == source },
            )
            val typed = secondMonth()
            assertEquals("1,000.00", typed.gross?.number)
            assertTrue(typed.correctable)
            val restore = assertIs<SaveOutcome.Refused>(pages.readAsPdfSays(typed.transaction))
            assertTrue(restore.reason.contains("Without what was typed", ignoreCase = true))

            val again = pages.correct(typed.transaction).single()
            val changed = again.copy(lines = again.lines.map { if (it.description == "Salary") it.copy(amount = "2,000.00") else it })
            save(pages.save(changed))
            assertEquals("2,000.00", secondMonth().gross?.number)
            assertEquals(2, payslips().size)
        }

    @Test
    fun `a new job is named on the form and its employer pays what it earns`() =
        payLedger {
            paid(1)
            val source = kept(SCAN)
            var form = assertNotNull(pages.fromFile(source, FileChoice(job = "")))
            assertEquals("Type the employer", form.copy(employer = "").problem(TODAY))
            form = form.copy(employer = "Birch Ltd", employee = "12", asset = checkNotNull(form.job).assets.single())
            assertEquals("A payslip needs a line", form.problem(TODAY))
            form = form.withLine(PayLineKind.EARNING)
            form = form.copy(lines = form.lines.map { it.copy(description = "Salary", amount = "500.00") })
            assertEquals("", form.problem(TODAY))
            save(pages.save(form))
            val job = pages.list(emptySet()).jobs.single { it.key == "Birch Ltd #12" }
            assertEquals(
                LocalDate(2025, 4, 6),
                job.years
                    .single()
                    .ref.start,
            )
        }

    @Test
    fun `a P60 that nothing reads starts from the year that it names`() =
        payLedger {
            paid(1, 2)
            val source = kept(P60_SCAN)
            val form = assertNotNull(pages.fromFile(source))
            assertTrue(form.document)
            assertEquals("Type this P60", form.title)
            assertEquals("5 April 2026", form.date)
            assertEquals("Type at least one figure", form.problem(TODAY))
            val filled =
                form.copy(totals = form.totals.map { if (it.figure == "Income tax") it.copy(amount = "200.00") else it })
            save(pages.save(filled))
            assertEquals(SourceState.IN_USE, state(source))
            assertNull(assertNotNull(pages.year(SUBJECT, LocalDate(2025, 4, 6))).fill)
        }

    @Test
    fun `a P60 of a job that is not here has the usual figures`() =
        payLedger {
            val form = assertNotNull(pages.fromFile(kept(P60_SCAN)))
            assertEquals(listOf("Taxable pay", "Income tax", "National Insurance"), form.totals.map { it.figure })
            assertEquals("6 April", form.job?.yearStarts)
            assertEquals("", form.employer)
        }

    @Test
    fun `a file stays as it was until the change is confirmed and a refusal can be tried again`() =
        payLedger {
            paid(1)
            val source = kept(SCAN)
            val form = assertNotNull(pages.fromFile(source))
            val gone = form.copy(mode = FormMode.Correct(source + 100, listOf(0)))
            assertIs<SaveOutcome.Refused>(pages.save(gone))
            assertIs<SaveOutcome.Asks<Preview>>(pages.save(form))
            assertEquals(SourceState.NOT_ADDED, state(source))
        }

    @Test
    fun `only a PDF that is kept can be typed`() =
        payLedger {
            assertNull(pages.fromFile(999))
            assertNull(pages.fromFile(kept("a,b".encodeToByteArray(), "rows.csv")))
        }
}
