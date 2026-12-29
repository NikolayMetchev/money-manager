package com.moneymanager.csvimporter

import com.moneymanager.pdf.PdfGlyph
import com.moneymanager.pdf.PdfLine
import com.moneymanager.pdf.PdfLineBuilder
import com.moneymanager.pdf.PdfPage
import com.moneymanager.pdf.PdfPageImage
import com.moneymanager.pdf.PdfPageSize
import com.moneymanager.pdf.PdfReadStep
import com.moneymanager.pdf.PdfRenderer
import com.moneymanager.pdf.PdfTextExtractor
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** What [readFile] tells the reader of a scan about each reading, which decides whether the scan is read again. */
class ScanRetryTest {
    private val strategy =
        StrategyJson.read(
            """{ "name": "Slip", "recognise": { "kind": "pdf", "columns": ["employer", "employee", "payDate"] },
                 "text": [
                   { "name": "Employer", "then": { "capture": "^Employer (?<employer>\\w+)$", "row": "every" } },
                   { "name": "Employee", "then": { "capture": "^Employee (?<employee>\\d+)$", "row": "every" } },
                   { "name": "Paid", "then": { "capture": "^Paid (?<payDate>\\d+)$", "row": "every" } }
                 ],
                 "rules": [] }""",
        )

    /** Whether the scan read as [lines] matched, and whether it could plausibly have. */
    private suspend fun verdict(vararg lines: String): Pair<Boolean, Boolean> {
        var verdict: Pair<Boolean, Boolean>? = null
        val page =
            PdfPage(
                1,
                lines.mapIndexed { index, line -> PdfGlyph(line, 10.0, 200.0, 700.0 - index * 20, 10.0, line.length) },
                hasVisibleText = false,
                readByOcr = true,
            )
        val scanner =
            object : PdfTextExtractor {
                override suspend fun extract(bytes: ByteArray) = listOf(page)

                override suspend fun extract(
                    bytes: ByteArray,
                    matches: ((List<PdfLine>) -> Boolean)?,
                    plausible: (List<PdfLine>) -> Boolean,
                    onStep: suspend (PdfReadStep) -> Unit,
                ): List<PdfPage> {
                    val read = PdfLineBuilder.build(listOf(page))
                    verdict = (matches?.invoke(read) == true) to plausible(read)
                    return listOf(page)
                }
            }
        val renderer =
            object : PdfRenderer {
                override suspend fun pageSizes(bytes: ByteArray) = listOf(PdfPageSize(612f, 792f))

                override suspend fun render(
                    bytes: ByteArray,
                    pageIndex: Int,
                    width: Int,
                    height: Int,
                ): PdfPageImage = error("Not drawn")
            }
        readFile(
            SourceFile("scan.pdf", byteArrayOf(1)),
            Instant.parse("2026-12-28T00:00:00Z"),
            listOf(strategy),
            pdf = PdfReader(scanner, renderer),
        )
        return checkNotNull(verdict)
    }

    @Test
    fun `a scan that a strategy reads matches`() =
        runTest {
            assertEquals(true to true, verdict("Employer Acme", "Employee 7", "Paid 1"))
        }

    @Test
    fun `a scan with nearly all a strategy asks for is worth reading again`() =
        runTest {
            assertEquals(false to true, verdict("Employer Acme", "Employee 7"))
        }

    @Test
    fun `a scan with little of what a strategy asks for is not`() =
        runTest {
            assertEquals(false to false, verdict("Employer Acme"))
            assertEquals(false to false, verdict("Dear Sir"))
        }
}
