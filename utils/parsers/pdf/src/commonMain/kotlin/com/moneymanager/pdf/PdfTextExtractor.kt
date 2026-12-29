package com.moneymanager.pdf

/**
 * One PDF character or OCR word. [left] and [right] are in points from the page's left edge, [baseline] is in
 * points from the bottom, and [size] is the font size or the OCR word height. OCR estimates the baseline from
 * the word box. [characterCount] is used to estimate spacing.
 */
data class PdfGlyph(
    val text: String,
    val left: Double,
    val right: Double,
    val baseline: Double,
    val size: Double,
    val characterCount: Int = 1,
)

/** A page's glyphs, in no particular order; [number] is 1-based. */
data class PdfPage(
    val number: Int,
    val glyphs: List<PdfGlyph>,
    val hasVisibleText: Boolean = glyphs.isNotEmpty(),
    /** Name and version of the tool that supplied the glyphs. */
    val tool: String? = null,
    val readByOcr: Boolean = false,
    internal val widerRows: Boolean = false,
    internal val rowSlope: Double = 0.0,
)

/**
 * Reads the characters a PDF draws, with their positions. A PDF stores no reading order (its text operators can
 * draw a page in any order), so lines are rebuilt from the positions by [PdfLineBuilder]. Implemented with pdfium on
 * every platform (in the browser its WebAssembly build, which loads asynchronously, hence `suspend`).
 * Where local OCR is available, pages with no visible embedded text are recognized as images.
 */
interface PdfTextExtractor {
    /**
     * Every page's glyphs.
     *
     * @throws PdfParseException if [bytes] isn't a readable PDF or OCR fails to read a scanned page.
     * @throws PdfUnsupportedPlatformException if this build cannot load PDFium.
     */
    suspend fun extract(bytes: ByteArray): List<PdfPage>

    /** [extract] for an extractor that can read a page again, as [extractPages] describes. Others read it once. */
    suspend fun extract(
        bytes: ByteArray,
        matches: ((List<PdfLine>) -> Boolean)?,
        plausible: (List<PdfLine>) -> Boolean,
        onStep: suspend (PdfReadStep) -> Unit = {},
    ): List<PdfPage> = extract(bytes)
}

/** A PDF or one of its scanned pages couldn't be read. */
class PdfParseException(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * PDFium is unavailable on this platform. Each PDF fails on its own during a folder import.
 */
class PdfUnsupportedPlatformException(
    message: String,
    cause: Throwable? = null,
) : UnsupportedOperationException(message, cause)

/** This platform's [PdfTextExtractor]. */
@Suppress("ktlint:standard:function-naming")
expect fun createPdfTextExtractor(): PdfTextExtractor

/** The PDF's text as lines (see [PdfLineBuilder]). */
suspend fun PdfTextExtractor.extractLines(
    bytes: ByteArray,
    plausible: (List<PdfLine>) -> Boolean = { true },
    matches: ((List<PdfLine>) -> Boolean)? = null,
): List<PdfLine> = PdfLineBuilder.build(extractPages(bytes, plausible, matches))

/**
 * Every page's glyphs. A scanned page (one with no visible text) is read by OCR where this build has it, and read again with
 * another layout if its lines don't satisfy [matches]; such a page keeps `hasVisibleText` false. It is read only once when
 * the first reading's lines aren't [plausible] either: nothing suggests that another reading would satisfy [matches].
 */
suspend fun PdfTextExtractor.extractPages(
    bytes: ByteArray,
    plausible: (List<PdfLine>) -> Boolean,
    matches: ((List<PdfLine>) -> Boolean)? = null,
    onStep: suspend (PdfReadStep) -> Unit = {},
): List<PdfPage> = extract(bytes, matches, plausible, onStep)

/** Why pdfium couldn't open a document, from `FPDF_GetLastError`'s code (fpdfview.h's `FPDF_ERR_*`). */
internal fun pdfiumOpenError(code: Long): PdfParseException {
    val reason =
        when (code) {
            1L -> "unknown error"
            2L -> "file not found or could not be opened"
            3L -> "not a PDF or corrupted"
            4L -> "password protected"
            5L -> "unsupported security scheme"
            6L -> "page not found or content error"
            else -> "pdfium error $code"
        }
    return PdfParseException("Not a readable PDF ($reason)")
}
