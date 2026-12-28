package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.importengineapi.PdfLineAddress
import com.moneymanager.importengineapi.PdfMethod
import com.moneymanager.importengineapi.PdfPageContent
import com.moneymanager.importengineapi.PdfTextLine
import com.moneymanager.pdf.PdfGlyph
import com.moneymanager.pdf.PdfPage
import com.moneymanager.pdf.PdfPageImage
import com.moneymanager.pdf.PdfPageSize
import com.moneymanager.pdf.PdfParseException
import com.moneymanager.pdf.PdfRenderer
import com.moneymanager.pdf.PdfTextExtractor
import com.moneymanager.pdf.PdfUnsupportedPlatformException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Instant

class PdfTest {
    private val statement = statementWith()

    private fun statementWith(paymentIf: String = "") =
        StrategyJson.read(
            """{ "name": "Card statement", "recognise": { "kind": "pdf", "columns": ["statementDate"] },
                 "text": [
                   { "name": "Statement date", "then": { "capture": "Statement date (?<statementDate>\\d\\d/\\d\\d/\\d\\d)", "row": "every" } },
                   { "name": "Payment", $paymentIf
                     "then": { "capture": "^(?<mon>[A-Z][a-z]{2}) (?<day>\\d{1,2}) {2,}(?<description>.+?) {2,}(?<amount>[\\d.]+)$",
                               "row": "new", "set": { "date": "{day} {mon}" } } },
                   { "name": "Credit", "then": { "capture": "^(?<credit>CR)$", "row": "same" } }
                 ],
                 "rules": [{ "then": { "time": { "read": "{day} {mon} 2013", "formats": ["d MMM yyyy"] },
                                       "description": "{description}",
                                       "lines": { "own": { "is": "own", "account": { "name": "Card" }, "asset": { "currency": "GBP" },
                                                           "amount": "-{amount}" },
                                                  "other": { "is": "claimed" } } } }] }""",
        )

    private fun typed(vararg lines: String) = listOf(PdfPageContent(PdfMethod.TYPED, null, lines.map { PdfTextLine(it) }))

    private fun PdfSheet.column(name: String) = cells.map { it[columns.indexOf(name)] }

    @Test
    fun `rows start and continue and carry the document values`() {
        val sheet =
            statement.pdfSheet(
                typed(
                    "Membership Rewards",
                    "Statement date 19/01/13",
                    "Dec 20   TESCO STORES   12.50",
                    "Jan 2   PAYMENT RECEIVED - THANK YOU   2609.36",
                    "CR",
                ),
                "a.pdf",
            )
        assertEquals(listOf("mon", "day", "description", "amount", "date", "credit", "statementDate"), sheet.columns)
        assertEquals(
            listOf(
                listOf("Dec", "20", "TESCO STORES", "12.50", "20 Dec", "", "19/01/13"),
                listOf("Jan", "2", "PAYMENT RECEIVED - THANK YOU", "2609.36", "2 Jan", "CR", "19/01/13"),
            ),
            sheet.cells,
        )
        // Each cell remembers its line, counted from 0; a value the document gave every row is on its own line.
        assertEquals(PdfLineAddress(0, 2), sheet.origins[Place.Cell(0, 0, 0)])
        assertEquals(PdfLineAddress(0, 4), sheet.origins[Place.Cell(0, 1, 5)])
        assertEquals(PdfLineAddress(0, 1), sheet.origins[Place.Cell(0, 1, 6)])
    }

    @Test
    fun `a document value captured after a row still fills it`() {
        val sheet = statement.pdfSheet(typed("Dec 20   TESCO   1.00", "Statement date 19/01/13"), "a.pdf")
        assertEquals(listOf("19/01/13"), sheet.column("statementDate"))
    }

    @Test
    fun `a continuation before any row and a skipped line are dropped`() {
        val skipping = statementWith(""""if": [{ "value": "{@text}", "matches": "Balance", "not": true }],""")
        val sheet = skipping.pdfSheet(typed("CR", "Jan 2   Balance brought   1.00", "Jan 3   CAFE   2.00"), "a.pdf")
        assertEquals(listOf("CAFE"), sheet.column("description"))
        // Nothing was ever captured as credit, so the sheet has no such column.
        assertEquals(false, "credit" in sheet.columns)
    }

    @Test
    fun `identical lines stay separate rows`() {
        val sheet = statement.pdfSheet(typed("Jan 3   CAFE   2.00", "Jan 3   CAFE   2.00"), "a.pdf")
        assertEquals(2, sheet.cells.size)
        assertEquals(listOf(PdfLineAddress(0, 0), PdfLineAddress(0, 1)), listOf(0, 1).map { sheet.origins[Place.Cell(0, it, 0)] })
    }

    @Test
    fun `each column of a two-column line starts its own row`() {
        val payslip =
            StrategyJson.read(
                """{ "name": "Payslip", "recognise": { "kind": "pdf", "columns": ["item"] },
                     "text": [
                       { "then": { "capture": "^(?<item>Salary) {2,}(?<amount>[\\d.]+)\\b", "row": "new", "set": { "kind": "earning" } } },
                       { "then": { "capture": " {2,}(?<item>Tax) {2,}(?<amount>[\\d.]+)$", "row": "new", "set": { "kind": "deduction" } } }
                     ] }""",
            )
        val sheet = payslip.pdfSheet(typed("Salary   100.00   Tax   20.00", "Salary   50.00"), "a.pdf")
        assertEquals(listOf("Salary", "Tax", "Salary"), sheet.column("item"))
        assertEquals(listOf("100.00", "20.00", "50.00"), sheet.column("amount"))
        assertEquals(listOf("earning", "deduction", "earning"), sheet.column("kind"))
        assertEquals(listOf(0, 0, 1), listOf(0, 1, 2).map { sheet.origins.getValue(Place.Cell(0, it, 0)).line })
    }

    @Test
    fun `a PDF is read through its text rules into one sheet whose cells know their lines`() =
        runTest {
            val pdf = reader(page(true, "Statement date 19/01/13", "Dec 20   TESCO STORES   12.50"))
            val file = assertIs<FileReading.Read>(readFile(SourceFile("s.pdf", BYTES), NOW, listOf(statement), pdf)).file
            assertEquals(
                listOf("Card" to "-12.5", null to "12.5"),
                file.batch.records
                    .single()
                    .amounts(),
            )
            assertEquals("TESCO STORES", file.rows.getValue(SourceRow(0, 0))[2])
            val content = assertNotNull(file.pdf)
            val page = content.pages.single()
            assertEquals(PdfMethod.PARSED, page.method)
            assertEquals("pdfium", page.tool)
            assertEquals(listOf("Statement date 19/01/13", "Dec 20   TESCO STORES   12.50"), page.lines.map { it.text })
            // The box is in hundredths of a point from the top left: the first line is above the second.
            val [first, second] = page.lines.map { assertNotNull(it.box) }
            assertEquals(true, first.top < second.top && first.left < first.right)
            assertEquals(PdfLineAddress(0, 1), content.cellOrigins[Place.Cell(0, 0, 2)])
        }

    @Test
    fun `a scanned page is read by OCR and says so`() =
        runTest {
            val pdf = reader(page(false, "Statement date 19/01/13", "Dec 20   TESCO STORES   12.50"))
            val page =
                assertIs<FileReading.Read>(readFile(SourceFile("s.pdf", BYTES), NOW, listOf(statement), pdf))
                    .file.pdf!!
                    .pages
                    .single()
            assertEquals(PdfMethod.OCR to "Tesseract", page.method to page.tool)
        }

    @Test
    fun `a page typed by a person is read in place of what was read from it`() =
        runTest {
            val pdf = reader(page(false, "Statement date 19/01/13", "Dec 2O   TESC0 STORES   l2.5O"))
            val wrong = readFile(SourceFile("s.pdf", BYTES), NOW, listOf(statement), pdf)
            assertEquals(emptyList(), assertIs<FileReading.Read>(wrong).file.batch.records)
            val typed = SourceFile("s.pdf", BYTES, typed = mapOf(0 to listOf("Statement date 19/01/13", "Dec 20   TESCO STORES   12.50")))
            val file = assertIs<FileReading.Read>(readFile(typed, NOW, listOf(statement), pdf)).file
            assertEquals(
                listOf("Card" to "-12.5", null to "12.5"),
                file.batch.records
                    .single()
                    .amounts(),
            )
            val page = requireNotNull(file.pdf).pages.single()
            assertEquals(PdfMethod.TYPED, page.method)
            assertEquals(null, page.lines.first().box)
        }

    @Test
    fun `a PDF nothing can read is imported from what was typed`() =
        runTest {
            val typed = SourceFile("s.pdf", BYTES, typed = mapOf(0 to listOf("Statement date 19/01/13", "Dec 20   TESCO   1.00")))
            val file = assertIs<FileReading.Read>(readFile(typed, NOW, listOf(statement), reader())).file
            assertEquals(1, file.batch.records.size)
            assertIs<FileReading.CannotRead>(readFile(SourceFile("s.pdf", BYTES), NOW, listOf(statement), reader()))
        }

    @Test
    fun `a PDF strategy fits a PDF by what its text rules capture`() =
        runTest {
            val payslip =
                StrategyJson.read(
                    """{ "name": "Payslip", "recognise": { "kind": "pdf", "columns": ["employer"] },
                         "text": [{ "then": { "capture": "^Employer (?<employer>.+)$", "row": "every" } }] }""",
                )
            val pdf = reader(page(true, "Statement date 19/01/13", "Dec 20   TESCO   1.00"))
            val reading = readFile(SourceFile("s.pdf", BYTES), NOW, listOf(payslip, statement), pdf)
            assertEquals(
                "Card statement",
                assertIs<FileReading.Read>(reading)
                    .file.batch.reading.strategy,
            )
            assertEquals(FileReading.NotRecognised, readFile(SourceFile("s.pdf", BYTES), NOW, listOf(payslip), pdf))
        }

    @Test
    fun `a PDF that cannot be read can still be typed whole`() =
        runTest {
            assertFailsWith<PdfParseException> { reader().read(BYTES) }
            val page = reader().read(BYTES, mapOf(0 to listOf("Paid 5"))).single()
            assertEquals(PdfMethod.TYPED, page.method)
            assertEquals(listOf("Paid 5"), page.lines.map { it.text })
        }

    @Test
    fun `a PDF on a platform that cannot read any can still be typed whole`() =
        runTest {
            val cannot = PdfUnsupportedPlatformException("No pdfium here")
            val reader = reader(unreadable = cannot)
            assertFailsWith<PdfUnsupportedPlatformException> { reader.read(BYTES) }
            assertEquals(PdfMethod.TYPED, reader.read(BYTES, mapOf(0 to listOf("Paid 5"))).single().method)
        }

    /** A page drawing [lines] one below the other, 12 points high; [visible] text, or a scan that OCR read. */
    private fun page(
        visible: Boolean,
        vararg lines: String,
    ) = PdfPage(
        1,
        lines.flatMapIndexed { index, line ->
            var left = 72.0
            line.split(Regex("(?<= )(?=\\S)")).map { part ->
                val word = part.trim()
                PdfGlyph(word, left, left + word.length * WIDTH, 700.0 - index * 14, 12.0, word.length).also { left += part.length * WIDTH }
            }
        },
        hasVisibleText = visible,
    )

    private fun reader(
        vararg pages: PdfPage,
        unreadable: Exception = PdfParseException("not a PDF"),
    ) = PdfReader(
        object : PdfTextExtractor {
            override suspend fun extract(bytes: ByteArray) = pages.toList().ifEmpty { throw unreadable }
        },
        object : PdfRenderer {
            override suspend fun pageSizes(bytes: ByteArray) = pages.map { PdfPageSize(612f, 792f) }

            override suspend fun render(
                bytes: ByteArray,
                pageIndex: Int,
                width: Int,
                height: Int,
            ): PdfPageImage = error("Not drawn")
        },
    )

    private companion object {
        val BYTES = byteArrayOf(1, 2, 3)
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
        const val WIDTH = 6.0
    }
}
