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
    override suspend fun extract(bytes: ByteArray): List<PdfPage> = extract(bytes, null, { true }, {})

    override suspend fun extract(
        bytes: ByteArray,
        matches: ((List<PdfLine>) -> Boolean)?,
        plausible: (List<PdfLine>) -> Boolean,
        onStep: suspend (PdfReadStep) -> Unit,
    ): List<PdfPage> {
        val pages = textExtractor.extract(bytes)
        if (ocr == null || pages.all { it.hasVisibleText }) return pages

        val sizes = renderer.pageSizes(bytes)

        // Ruled and faint scans sometimes read better as a single column or at another resolution.
        val retries =
            listOf(
                OcrLayout.SINGLE_BLOCK to OCR_DPI,
                OcrLayout.AUTOMATIC to OCR_DPI,
                OcrLayout.SINGLE_COLUMN to OCR_DPI,
                OcrLayout.SPARSE to HIGH_OCR_DPI,
                OcrLayout.SINGLE_BLOCK to LOW_OCR_DPI,
                OcrLayout.AUTOMATIC to LOW_OCR_DPI,
            )
        val scanned = pages.count { !it.hasVisibleText }

        suspend fun recognizePages(
            attempt: Int,
            layout: OcrLayout,
            dpi: Double = OCR_DPI,
        ): List<PdfPage> {
            var page = 0
            return pages.map {
                if (it.hasVisibleText) {
                    it
                } else {
                    onStep(PdfReadStep.Scanning(++page, scanned, attempt, retries.size + 1))
                    recognize(bytes, it, sizes[it.number - 1], ocr, layout, dpi)
                }
            }
        }

        val first = recognizePages(1, OcrLayout.SPARSE)
        if (matches == null) return first
        matchingRows(first, matches)?.let { return it }
        // Every retry reads every scanned page again, which a file nothing could make sense of isn't worth.
        if (readings(first).none { plausible(PdfLineBuilder.build(it)) }) return first

        for ([index, way] in retries.withIndex()) {
            val [layout, dpi] = way
            val retry =
                try {
                    recognizePages(index + 2, layout, dpi)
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
    ): List<PdfPage>? = readings(pages).firstOrNull { matches(PdfLineBuilder.build(it)) }

    /** The ways the words of one OCR pass can be put into rows: as read, straightened, and with wider rows. */
    private fun readings(pages: List<PdfPage>): Sequence<List<PdfPage>> =
        sequence {
            yield(pages)
            val straightened =
                pages.map { page ->
                    if (page.readByOcr) page.copy(rowSlope = estimatedSlope(page.glyphs)) else page
                }
            if (straightened != pages) yield(straightened)
            for (candidate in listOf(straightened, pages).distinct()) {
                yield(candidate.map { if (it.readByOcr) it.copy(widerRows = true) else it })
            }
        }

    private suspend fun recognize(
        bytes: ByteArray,
        page: PdfPage,
        size: PdfPageSize,
        ocr: Ocr,
        layout: OcrLayout,
        dpi: Double,
    ): PdfPage {
        val scale = minOf(dpi / POINTS_PER_INCH, MAX_OCR_SIDE / maxOf(size.width, size.height).toDouble())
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
private const val HIGH_OCR_DPI = 400.0
private const val LOW_OCR_DPI = 225.0
private const val POINTS_PER_INCH = 72.0
private const val MAX_OCR_SIDE = 4096
