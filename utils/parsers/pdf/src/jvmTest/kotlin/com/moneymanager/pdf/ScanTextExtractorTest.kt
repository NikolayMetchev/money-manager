package com.moneymanager.pdf

import com.moneymanager.ocr.OcrLayout
import com.moneymanager.ocr.OcrWord
import com.moneymanager.pdf.testing.PdfText
import com.moneymanager.pdf.testing.STATEMENT_EXCERPT_PDF
import com.moneymanager.pdf.testing.minimalPdf
import com.moneymanager.pdf.testing.minimalPdfPages
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScanTextExtractorTest {
    @Test
    fun `retries a scan only when its first pass has no match`() =
        runTest {
            val embedded = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
            val attempts = mutableListOf<OcrLayout>()
            val extractor =
                ScanTextExtractor(embedded, embedded) { image ->
                    attempts += image.layout
                    val word = if (image.layout == OcrLayout.SPARSE) "First" else "Retry"
                    listOf(OcrWord(word, 10, 10, 110, 30))
                }
            val pdf = minimalPdf()
            assertEquals("First", extractor.extractLines(pdf) { it.single().text == "First" }.single().text)
            assertEquals(listOf(OcrLayout.SPARSE), attempts.toList())
            attempts.clear()
            assertEquals("Retry", extractor.extractLines(pdf) { it.single().text == "Retry" }.single().text)
            assertEquals(listOf(OcrLayout.SPARSE, OcrLayout.SINGLE_BLOCK), attempts.toList())
            assertEquals("First", extractor.extractLines(pdf) { false }.single().text)
        }

    @Test
    fun `each scanned page is told of before it is read and again for each other way`() =
        runTest {
            val embedded = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
            val extractor = ScanTextExtractor(embedded, embedded) { listOf(OcrWord("Unreadable", 10, 10, 110, 30)) }
            val steps = mutableListOf<PdfReadStep>()
            extractor.extractPages(minimalPdf(), plausible = { true }, matches = { false }, onStep = { steps += it })
            assertContentEquals((1..7).map { PdfReadStep.Scanning(1, 1, it, 7) }, steps)

            // A page that holds its own text is neither scanned nor counted.
            steps.clear()
            val mixed = minimalPdfPages(listOf(listOf(PdfText(100, 700, "Typed")), emptyList()))
            extractor.extractPages(mixed, plausible = { false }, matches = { false }, onStep = { steps += it })
            assertContentEquals(listOf(PdfReadStep.Scanning(1, 1, 1, 7)), steps)
        }

    @Test
    fun `a scan can retry its resolution when the standard layouts fail`() =
        runTest {
            val embedded = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
            val attempts = mutableListOf<Int>()
            val extractor =
                ScanTextExtractor(embedded, embedded) { image ->
                    attempts += image.resolution
                    val word = if (image.resolution > 300) "Readable" else "Unreadable"
                    listOf(OcrWord(word, 10, 10, 110, 30))
                }
            val lines = extractor.extractLines(minimalPdf()) { it.single().text == "Readable" }
            assertEquals("Readable", lines.single().text)
            assertEquals(listOf(300, 300, 300, 300), attempts.dropLast(1))
            assertTrue(attempts.last() > 300)
        }

    @Test
    fun `a scan that could not plausibly match is read once for each page`() =
        runTest {
            val embedded = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
            var attempts = 0
            val extractor =
                ScanTextExtractor(embedded, embedded) {
                    attempts++
                    listOf(OcrWord("Unrelated", 10, 10, 110, 30))
                }
            val lines = extractor.extractLines(minimalPdf(), matches = { false }, plausible = { false })
            assertEquals("Unrelated", lines.single().text)
            assertEquals(1, attempts)
        }

    @Test
    fun `a scan can align slightly tilted columns without another OCR call`() =
        runTest {
            val embedded = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
            var attempts = 0
            val extractor =
                ScanTextExtractor(embedded, embedded) {
                    attempts++
                    listOf(OcrWord("Amount", 10, 10, 100, 30), OcrWord("20.00", 150, 21, 210, 41))
                }
            val lines = extractor.extractLines(minimalPdf()) { candidate -> candidate.singleOrNull()?.text?.contains("20.00") == true }
            assertEquals(1, lines.size)
            assertEquals(1, attempts)
        }

    @Test
    fun `recognizes a page with an invisible text layer`() =
        runTest {
            val embedded = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
            val extractor = ScanTextExtractor(embedded, embedded) { listOf(OcrWord("Recognized", 10, 10, 110, 30)) }
            val pdf = minimalPdf(PdfText(72, 700, "Stale text"), invisible = true)
            assertEquals("Stale text", embedded.extractLines(pdf).single().text)
            assertEquals("Recognized", extractor.extractLines(pdf).single().text)
        }

    @Test
    fun `keeps embedded text without invoking OCR`() =
        runTest {
            val embedded = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
            val extractor = ScanTextExtractor(embedded, embedded) { error("OCR called on a text page") }

            assertEquals(embedded.extract(STATEMENT_EXCERPT_PDF), extractor.extract(STATEMENT_EXCERPT_PDF))
        }

    @Test
    fun `renders a textless page and preserves OCR column gaps`() =
        runTest {
            val embedded = PdfiumSession { JvmPdfium(PdfiumLibrary.load()) }
            val extractor =
                ScanTextExtractor(embedded, embedded) { image ->
                    assertEquals(2550, image.width)
                    assertEquals(3300, image.height)
                    listOf(
                        OcrWord("Basic", 10, 10, 55, 30),
                        OcrWord("Pay", 61, 11, 91, 31),
                        OcrWord("2,609.36", 380, 12, 450, 30),
                    )
                }

            val line = extractor.extractLines(minimalPdf()).single()
            assertEquals(1, line.page)
            assertEquals(1, line.number)
            assertTrue(Regex("""^Basic Pay\s{2,}2,609\.36$""").matches(line.text), line.text)
        }
}
