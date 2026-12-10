package com.moneymanager.pdf

import com.moneymanager.ocr.OcrImage
import com.moneymanager.ocr.createOcr
import com.moneymanager.pdf.testing.STATEMENT_EXCERPT_PDF
import kotlinx.coroutines.test.runTest
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PdfiumRendererTest {
    private val renderer = createPdfRenderer()

    @Test
    fun `reports each page size in points`() =
        runTest {
            val sizes = renderer.pageSizes(STATEMENT_EXCERPT_PDF)
            assertEquals(1, sizes.size)
            assertTrue(sizes[0].width > 0f && sizes[0].height > 0f, sizes.toString())
        }

    @Test
    fun `draws a page as opaque RGBA on white`() =
        runTest {
            val size = renderer.pageSizes(STATEMENT_EXCERPT_PDF).single()
            val width = size.width.roundToInt()
            val height = size.height.roundToInt()
            val image = renderer.render(STATEMENT_EXCERPT_PDF, 0, width, height)
            assertEquals(width, image.width)
            assertEquals(height, image.height)
            assertEquals(width * height * 4, image.rgba.size)
            assertEquals(listOf(-1, -1, -1, -1), image.rgba.take(4).map { it.toInt() }, "the corner is white")
            assertTrue((3 until image.rgba.size step 4).all { image.rgba[it] == (-1).toByte() }, "every pixel is opaque")
            assertTrue(image.rgba.any { it != (-1).toByte() }, "the text is drawn")
        }

    @Test
    fun `bundled OCR reads words and positions from rendered pixels`() =
        runTest {
            val ocr = createOcr() ?: return@runTest
            val image = renderer.render(STATEMENT_EXCERPT_PDF, 0, 1224, 1584)
            val words = ocr.recognize(OcrImage(image.rgba, image.width, image.height, resolution = 144))
            val label = words.first { it.text == "PAYMENT" }
            val amount = words.first { it.text == "2,609.36" }
            assertTrue(amount.left > label.right)
            assertTrue(label.top < amount.bottom && amount.top < label.bottom)
        }

    @Test
    fun `a page past the last fails as a parse error`() =
        runTest {
            assertFailsWith<PdfParseException> { renderer.render(STATEMENT_EXCERPT_PDF, 1, 10, 10) }
        }

    @Test
    fun `bytes that are not a PDF fail as a parse error`() =
        runTest {
            assertFailsWith<PdfParseException> { renderer.pageSizes("not a pdf".encodeToByteArray()) }
        }
}
