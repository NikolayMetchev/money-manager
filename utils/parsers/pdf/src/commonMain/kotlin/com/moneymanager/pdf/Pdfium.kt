package com.moneymanager.pdf

import co.touchlab.kermit.Logger
import com.moneymanager.files.absolutePath
import com.moneymanager.files.appDataDirectory
import com.moneymanager.files.writeAtomically
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

/**
 * pdfium's document and text calls (`fpdfview.h`, `fpdf_text.h`), bound per platform over its handle type [H].
 * [extract] walks a document with them, so every platform that binds them reads a PDF as the same glyphs.
 */
internal abstract class Pdfium<H : Any> {
    /** Runs [block] on [bytes] opened as a document, kept readable until it closes; throws [pdfiumOpenError]. */
    protected abstract fun <R> withDocument(
        bytes: ByteArray,
        block: (H) -> R,
    ): R

    protected abstract fun pageCount(document: H): Int

    protected abstract fun loadPage(
        document: H,
        index: Int,
    ): H?

    protected abstract fun closePage(page: H)

    protected abstract fun loadTextPage(page: H): H?

    protected abstract fun closeTextPage(textPage: H)

    protected abstract fun charCount(textPage: H): Int

    protected abstract fun isGenerated(
        textPage: H,
        index: Int,
    ): Boolean

    protected abstract fun isVisibleText(
        textPage: H,
        index: Int,
    ): Boolean

    protected abstract fun unicode(
        textPage: H,
        index: Int,
    ): Int

    /** The char's loose box's left and right, and its origin's y, or null when pdfium has none. */
    protected abstract fun position(
        textPage: H,
        index: Int,
    ): CharPosition?

    protected abstract fun fontSize(
        textPage: H,
        index: Int,
    ): Double

    protected abstract fun pageWidth(page: H): Float

    protected abstract fun pageHeight(page: H): Float

    /** The page drawn on white into a [width] × [height] RGBA buffer, row after row with no padding. */
    protected abstract fun renderPage(
        page: H,
        width: Int,
        height: Int,
    ): ByteArray

    protected data class CharPosition(
        val left: Double,
        val right: Double,
        val baseline: Double,
    )

    fun extract(bytes: ByteArray): List<PdfPage> =
        withDocument(bytes) { document ->
            (0 until pageCount(document)).map { index -> withPage(document, index) { readPage(it, index + 1) } }
        }

    fun pageSizes(bytes: ByteArray): List<PdfPageSize> =
        withDocument(bytes) { document ->
            (0 until pageCount(document)).map { index ->
                withPage(document, index) { PdfPageSize(pageWidth(it), pageHeight(it)) }
            }
        }

    fun render(
        bytes: ByteArray,
        pageIndex: Int,
        width: Int,
        height: Int,
    ): PdfPageImage {
        requireRenderSize(width, height)
        return withDocument(bytes) { document ->
            if (pageIndex !in 0 until pageCount(document)) throw PdfParseException("No page ${pageIndex + 1}")
            withPage(document, pageIndex) { PdfPageImage(width, height, renderPage(it, width, height)) }
        }
    }

    private fun <R> withPage(
        document: H,
        index: Int,
        block: (H) -> R,
    ): R {
        val page = loadPage(document, index) ?: throw PdfParseException("Page ${index + 1} can't be read")
        try {
            return block(page)
        } finally {
            closePage(page)
        }
    }

    private fun readPage(
        page: H,
        number: Int,
    ): PdfPage {
        val textPage = loadTextPage(page) ?: return PdfPage(number, emptyList(), tool = PDFIUM_TOOL)
        try {
            var visible = false
            val glyphs =
                (0 until charCount(textPage)).mapNotNull { index ->
                    glyph(textPage, index)?.also {
                        if (!visible) visible = isVisibleText(textPage, index)
                    }
                }
            return PdfPage(number, glyphs, visible, PDFIUM_TOOL)
        } finally {
            closeTextPage(textPage)
        }
    }

    private fun glyph(
        textPage: H,
        index: Int,
    ): PdfGlyph? {
        // pdfium adds spaces and line breaks of its own; the line builder works spacing out from positions instead.
        if (isGenerated(textPage, index)) return null
        val text = pdfiumGlyphText(unicode(textPage, index)) ?: return null
        val position = position(textPage, index) ?: return null
        return PdfGlyph(text, position.left, position.right, position.baseline, fontSize(textPage, index))
    }
}

/**
 * The [PdfTextExtractor] and [PdfRenderer] over the [Pdfium] [load] binds on first use. pdfium isn't thread-safe, so
 * reading and drawing share one: one call at a time.
 */
internal class PdfiumSession(
    private val load: () -> Pdfium<*>,
) : PdfTextExtractor,
    PdfRenderer {
    private val lock = Mutex()
    private var pdfium: Pdfium<*>? = null

    private suspend fun <R> use(block: (Pdfium<*>) -> R): R = lock.withLock { block(pdfium ?: load().also { pdfium = it }) }

    override suspend fun extract(bytes: ByteArray): List<PdfPage> = use { it.extract(bytes) }

    override suspend fun pageSizes(bytes: ByteArray): List<PdfPageSize> = use { it.pageSizes(bytes) }

    override suspend fun render(
        bytes: ByteArray,
        pageIndex: Int,
        width: Int,
        height: Int,
    ): PdfPageImage = use { it.render(bytes, pageIndex, width, height) }
}

internal const val INVISIBLE_TEXT_RENDER_MODE = 3

private const val MAX_CODE_POINT = 0x10FFFF
private const val SUPPLEMENTARY_START = 0x10000
private const val HIGH_SURROGATE_START = 0xD800
private const val LOW_SURROGATE_START = 0xDC00
private const val SURROGATE_BITS = 10
private const val LOW_SURROGATE_MASK = 0x3FF

// Kotlin's whitespace also counts these no-break spaces, which Java's Character.isWhitespace (what the JVM
// extractor first used) keeps as text.
private val NO_BREAK_SPACES = setOf(' ', ' ', ' ')

/**
 * A glyph's text from the code point pdfium reports, or null for whitespace and code points that aren't characters,
 * which the line builder leaves to the glyphs' positions.
 */
internal fun pdfiumGlyphText(codePoint: Int): String? {
    if (codePoint !in 1..MAX_CODE_POINT) return null
    if (codePoint < SUPPLEMENTARY_START) {
        val char = codePoint.toChar()
        return char.takeUnless { it.isWhitespace() && it !in NO_BREAK_SPACES }?.toString()
    }
    val offset = codePoint - SUPPLEMENTARY_START
    return charArrayOf(
        (HIGH_SURROGATE_START + (offset shr SURROGATE_BITS)).toChar(),
        (LOW_SURROGATE_START + (offset and LOW_SURROGATE_MASK)).toChar(),
    ).concatToString()
}

/**
 * Writes a pdfium shared library this build carries to a file, as a library has to be one to be loaded: once under
 * `~/.moneymanager/native/pdfium-<build>/`, beside the license notices a binary distribution of it carries.
 */
internal object PdfiumLibraryFile {
    private const val RADIX = 36
    private val logger = Logger.withTag("PdfiumLibraryFile")

    /**
     * Writes [bytes] as [name] and returns its absolute path. [version] is the library's VERSION file, which names
     * the build, and [notices] its license notices.
     */
    fun unpack(
        name: String,
        bytes: ByteArray,
        version: String?,
        notices: ByteArray? = null,
    ): String {
        val build = version?.let(::buildNumber) ?: bytes.contentHashCode().toUInt().toString(16)
        val file =
            try {
                Path(appDataDirectory(), "native", "pdfium-$build", name).also { write(it, bytes, notices) }
            } catch (e: IOException) {
                // A read-only home (a sandboxed test): a directory of this process's own, never a shared name
                // another user could have put a library at.
                logger.w(e) { "Can't unpack pdfium under the home directory; using a temporary directory" }
                Path(SystemTemporaryDirectory, "moneymanager-pdfium-${Random.nextLong().toULong().toString(RADIX)}")
                    .also { SystemFileSystem.createDirectories(it, mustCreate = true) }
                    .let { Path(it, name) }
                    .also { write(it, bytes, notices) }
            }
        return absolutePath(file).toString()
    }

    private fun write(
        file: Path,
        bytes: ByteArray,
        notices: ByteArray?,
    ) {
        if (SystemFileSystem.metadataOrNull(file)?.size != bytes.size.toLong()) writeAtomically(file, bytes)
        if (notices != null) {
            val noticesFile = Path(checkNotNull(file.parent), "LICENSES.txt")
            if (SystemFileSystem.metadataOrNull(noticesFile)?.size != notices.size.toLong()) {
                writeAtomically(noticesFile, notices)
            }
        }
    }

    // VERSION holds `MAJOR=…`, `MINOR=…`, `BUILD=…`, `PATCH=…` lines.
    private fun buildNumber(version: String): String? =
        version
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("BUILD=") }
            ?.removePrefix("BUILD=")
}
