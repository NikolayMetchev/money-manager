package com.moneymanager.pdf

import com.moneymanager.ocr.Ocr
import com.moneymanager.ocr.OcrException
import com.moneymanager.ocr.OcrImage
import com.moneymanager.ocr.OcrLayout
import com.moneymanager.ocr.createOcr
import kotlin.math.roundToInt

internal class ScanTextExtractor(
    private val textExtractor: PdfTextExtractor,
    private val renderer: PdfRenderer,
    private val ocr: Ocr? = createOcr(),
) : PdfTextExtractor {
    override suspend fun extract(bytes: ByteArray): List<PdfPage> = extract(bytes, null)

    suspend fun extract(
        bytes: ByteArray,
        matches: ((List<PdfLine>) -> Boolean)?,
    ): List<PdfPage> {
        val pages = textExtractor.extract(bytes)
        if (ocr == null || pages.all { it.hasVisibleText }) return pages

        val sizes = renderer.pageSizes(bytes)

        suspend fun recognizePages(layout: OcrLayout): List<PdfPage> =
            pages.map { page ->
                if (!page.hasVisibleText) recognize(bytes, page, sizes[page.number - 1], ocr, layout) else page
            }

        val first = recognizePages(OcrLayout.SPARSE)
        if (matches == null) return first
        matchingRows(first, matches)?.let { return it }

        for (layout in listOf(OcrLayout.SINGLE_BLOCK, OcrLayout.AUTOMATIC)) {
            val retry =
                try {
                    recognizePages(layout)
                } catch (_: PdfParseException) {
                    continue
                }
            matchingRows(retry, matches)?.let { return it }
        }
        return first
    }

    private fun matchingRows(
        pages: List<PdfPage>,
        matches: (List<PdfLine>) -> Boolean,
    ): List<PdfPage>? {
        if (matches(PdfLineBuilder.build(pages))) return pages
        val straightened =
            pages.map { page ->
                if (page.readByOcr) page.copy(rowSlope = estimatedSlope(page.glyphs)) else page
            }
        if (straightened != pages && matches(PdfLineBuilder.build(straightened))) return straightened
        for (candidate in listOf(straightened, pages).distinct()) {
            val wider = candidate.map { if (it.readByOcr) it.copy(widerRows = true) else it }
            if (matches(PdfLineBuilder.build(wider))) return wider
        }
        return null
    }

    private suspend fun recognize(
        bytes: ByteArray,
        page: PdfPage,
        size: PdfPageSize,
        ocr: Ocr,
        layout: OcrLayout,
    ): PdfPage {
        val scale = minOf(OCR_DPI / POINTS_PER_INCH, MAX_OCR_SIDE / maxOf(size.width, size.height).toDouble())
        val width = (size.width * scale).roundToInt().coerceAtLeast(1)
        val height = (size.height * scale).roundToInt().coerceAtLeast(1)
        val resolution = (scale * POINTS_PER_INCH).roundToInt().coerceAtLeast(1)
        val image = renderer.render(bytes, page.number - 1, width, height)
        val words =
            try {
                ocr.recognize(OcrImage(image.rgba, width, height, resolution, layout))
            } catch (e: OcrException) {
                throw PdfParseException("OCR failed on page ${page.number}: ${e.message}", e)
            }
        if (words.isEmpty()) return page
        val xScale = size.width.toDouble() / width
        val yScale = size.height.toDouble() / height
        return page.copy(
            tool = TESSERACT_TOOL,
            readByOcr = true,
            glyphs =
                words.map { word ->
                    PdfGlyph(
                        text = word.text,
                        left = word.left * xScale,
                        right = word.right * xScale,
                        // The centers align across columns even when the words have different descenders.
                        baseline = size.height - (word.top + word.bottom) * yScale / 2,
                        size = (word.bottom - word.top) * yScale,
                        characterCount = word.text.length,
                    )
                },
        )
    }
}

private const val OCR_DPI = 300.0
private const val POINTS_PER_INCH = 72.0
private const val MAX_OCR_SIDE = 4096
