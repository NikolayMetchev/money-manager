package com.moneymanager.pdf

/** A page's size in points (1/72 inch), as pdfium reports it: rotation applied. */
data class PdfPageSize(
    val width: Float,
    val height: Float,
)

/** A rendered page: [width] × [height] pixels, four bytes each (red, green, blue, alpha), row after row, opaque. */
class PdfPageImage(
    val width: Int,
    val height: Int,
    val rgba: ByteArray,
)

/**
 * Draws a PDF's pages, with the pdfium [PdfTextExtractor] reads them with. Every call opens the file's bytes afresh,
 * so a caller keeps only the file.
 */
interface PdfRenderer {
    /**
     * Every page's size, in page order.
     *
     * @throws PdfParseException if [bytes] isn't a PDF pdfium can open.
     * @throws PdfUnsupportedPlatformException if this build has no pdfium for the OS, CPU or ABI it runs on.
     */
    suspend fun pageSizes(bytes: ByteArray): List<PdfPageSize>

    /**
     * Page [pageIndex] (0-based) drawn on white, stretched to [width] × [height] pixels: pass its [PdfPageSize]
     * times a scale to keep its proportions. Each side is at most [MAX_RENDER_SIDE].
     *
     * @throws PdfParseException if [bytes] isn't a PDF pdfium can open, or the page can't be read.
     * @throws PdfUnsupportedPlatformException if this build has no pdfium for the OS, CPU or ABI it runs on.
     */
    suspend fun render(
        bytes: ByteArray,
        pageIndex: Int,
        width: Int,
        height: Int,
    ): PdfPageImage

    companion object {
        /** The longest side [render] draws, which keeps one page's pixels to 256 MB. */
        const val MAX_RENDER_SIDE = 8192
    }
}

/** This platform's [PdfRenderer]. */
@Suppress("ktlint:standard:function-naming")
expect fun createPdfRenderer(): PdfRenderer

internal fun requireRenderSize(
    width: Int,
    height: Int,
) {
    require(width in 1..PdfRenderer.MAX_RENDER_SIDE && height in 1..PdfRenderer.MAX_RENDER_SIDE) {
        "Can't render a page at $width × $height pixels"
    }
}

/** pdfium's `FPDFBitmap_BGRA`: the bitmap format every platform renders into, on a buffer the caller owns. */
internal const val PDFIUM_BITMAP_BGRA = 4

/** Opaque white, as `FPDFBitmap_FillRect` takes a colour (0xAARRGGBB). */
internal const val PDFIUM_WHITE = 0xFFFFFFFFL

/** `FPDF_ANNOT | FPDF_REVERSE_BYTE_ORDER`: annotations drawn too, and the bitmap's bytes in RGBA order. */
internal const val PDFIUM_RENDER_FLAGS = 0x01 or 0x10

internal const val RGBA_BYTES = 4
