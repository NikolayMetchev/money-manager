@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.pdf

import kotlinx.coroutines.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray
import org.khronos.webgl.toInt8Array
import kotlin.js.ExperimentalWasmJsInterop

private const val BASELINE_OFFSET = 3
private const val SIZE_OFFSET = 4

@Suppress("ktlint:standard:function-naming")
actual fun createPdfTextExtractor(): PdfTextExtractor = ScanTextExtractor(WebPdfium, WebPdfium)

@Suppress("ktlint:standard:function-naming")
actual fun createPdfRenderer(): PdfRenderer = WebPdfium

/**
 * [PdfTextExtractor] and [PdfRenderer] over pdfium's WebAssembly build (`@embedpdf/pdfium`): the same calls [Pdfium]
 * makes on the other platforms, so a PDF reads as the same lines and draws as the same pixels in the browser. Each
 * runs in one JavaScript call per document rather than one interop call per glyph. The module loads on first use.
 * One call runs at a time, as pdfium isn't reentrant.
 */
internal object WebPdfium : PdfTextExtractor, PdfRenderer {
    private val lock = Mutex()
    private var pdfium: JsAny? = null

    private suspend fun <R> use(block: (JsAny) -> R): R =
        lock.withLock { block(pdfium ?: init(newObject()).await<JsAny>().also(::initLibrary).also { pdfium = it }) }

    override suspend fun extract(bytes: ByteArray): List<PdfPage> =
        use { module ->
            val result = opened(extractPages(module, bytes.toInt8Array()))
            (0 until pageCount(result)).map { index ->
                if (pageMissing(result, index)) throw PdfParseException("Page ${index + 1} can't be read")
                PdfPage(index + 1, glyphs(pageNumbers(result, index)), tool = WEB_PDFIUM_TOOL)
            }
        }

    override suspend fun pageSizes(bytes: ByteArray): List<PdfPageSize> =
        use { module ->
            val result = opened(pageSizes(module, bytes.toInt8Array()))
            (0 until pageCount(result)).map { index ->
                if (pageMissing(result, index)) throw PdfParseException("Page ${index + 1} can't be read")
                val size = pageNumbers(result, index)
                PdfPageSize(numberAt(size, 0).toFloat(), numberAt(size, 1).toFloat())
            }
        }

    override suspend fun render(
        bytes: ByteArray,
        pageIndex: Int,
        width: Int,
        height: Int,
    ): PdfPageImage {
        requireRenderSize(width, height)
        return use { module ->
            val result = opened(renderPage(module, bytes.toInt8Array(), pageIndex, width, height))
            when (val failure = renderFailure(result)) {
                null -> PdfPageImage(width, height, pixels(result).toByteArray())
                else -> throw PdfParseException(failure)
            }
        }
    }

    private fun opened(result: JsAny): JsAny {
        val error = openError(result)
        if (error >= 0) throw pdfiumOpenError(error.toLong())
        return result
    }
}

// A page's glyphs as extractPages lays them out: code point, left, right, baseline and font size for each.
private const val GLYPH_FIELDS = 5

private fun glyphs(numbers: JsAny): List<PdfGlyph> =
    (0 until length(numbers) / GLYPH_FIELDS).mapNotNull { glyph ->
        val at = glyph * GLYPH_FIELDS
        pdfiumGlyphText(numberAt(numbers, at).toInt())?.let { text ->
            PdfGlyph(
                text = text,
                left = numberAt(numbers, at + 1),
                right = numberAt(numbers, at + 2),
                baseline = numberAt(numbers, at + BASELINE_OFFSET),
                size = numberAt(numbers, at + SIZE_OFFSET),
            )
        }
    }

private fun newObject(): JsAny = js("new Object()")

// The parameter is read by the JavaScript.
@Suppress("UnusedParameter")
private fun initLibrary(module: JsAny): Unit = js("module.FPDF_InitLibrary()")

/**
 * Every page's glyphs in one call, so the loop stays in JavaScript: `{error: code}` when pdfium can't open the
 * document, else `{pages}`, each page a Float64Array of [GLYPH_FIELDS] numbers per glyph, or null when it can't be
 * loaded. pdfium's own spaces and line breaks (`FPDFText_IsGenerated`) are skipped, as on the JVM.
 */
@Suppress("UnusedParameter", "LongMethod")
private fun extractPages(
    module: JsAny,
    bytes: Int8Array,
): JsAny =
    js(
        """(function () {
            var p = module.pdfium;
            var heap = p.wasmExports;
            var data = heap.malloc(bytes.length || 1);
            p.HEAPU8.set(new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.length), data);
            var doc = module.FPDF_LoadMemDocument(data, bytes.length, null);
            if (!doc) {
                var code = module.FPDF_GetLastError();
                heap.free(data);
                return { error: code };
            }
            var box = heap.malloc(16);
            var origin = heap.malloc(16);
            var pages = [];
            try {
                var count = module.FPDF_GetPageCount(doc);
                for (var i = 0; i < count; i++) {
                    var page = module.FPDF_LoadPage(doc, i);
                    if (!page) {
                        pages.push(null);
                        continue;
                    }
                    var numbers = [];
                    var text = module.FPDFText_LoadPage(page);
                    if (text) {
                        var chars = module.FPDFText_CountChars(text);
                        for (var c = 0; c < chars; c++) {
                            if (module.FPDFText_IsGenerated(text, c) === 1) continue;
                            if (!module.FPDFText_GetLooseCharBox(text, c, box)) continue;
                            if (!module.FPDFText_GetCharOrigin(text, c, origin, origin + 8)) continue;
                            numbers.push(
                                module.FPDFText_GetUnicode(text, c),
                                p.HEAPF32[box >> 2],
                                p.HEAPF32[(box >> 2) + 2],
                                p.HEAPF64[(origin + 8) >> 3],
                                module.FPDFText_GetFontSize(text, c)
                            );
                        }
                        module.FPDFText_ClosePage(text);
                    }
                    module.FPDF_ClosePage(page);
                    pages.push(new Float64Array(numbers));
                }
            } finally {
                module.FPDF_CloseDocument(doc);
                heap.free(origin);
                heap.free(box);
                heap.free(data);
            }
            return { error: -1, pages: pages };
        })()""",
    )

/** `{error: code}` when pdfium can't open the document, else `{pages}`, each a page's `[width, height]` or null. */
@Suppress("UnusedParameter")
private fun pageSizes(
    module: JsAny,
    bytes: Int8Array,
): JsAny =
    js(
        """(function () {
            var heap = module.pdfium.wasmExports;
            var data = heap.malloc(bytes.length || 1);
            module.pdfium.HEAPU8.set(new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.length), data);
            var doc = module.FPDF_LoadMemDocument(data, bytes.length, null);
            if (!doc) {
                var code = module.FPDF_GetLastError();
                heap.free(data);
                return { error: code };
            }
            var pages = [];
            try {
                var count = module.FPDF_GetPageCount(doc);
                for (var i = 0; i < count; i++) {
                    var page = module.FPDF_LoadPage(doc, i);
                    if (!page) {
                        pages.push(null);
                        continue;
                    }
                    pages.push([module.FPDF_GetPageWidthF(page), module.FPDF_GetPageHeightF(page)]);
                    module.FPDF_ClosePage(page);
                }
            } finally {
                module.FPDF_CloseDocument(doc);
                heap.free(data);
            }
            return { error: -1, pages: pages };
        })()""",
    )

private fun renderPage(
    module: JsAny,
    bytes: Int8Array,
    index: Int,
    width: Int,
    height: Int,
): JsAny = drawPage(module, bytes, index, width, height, PDFIUM_BITMAP_BGRA, PDFIUM_WHITE.toInt(), PDFIUM_RENDER_FLAGS)

/**
 * Page [index] drawn on [white] into a [width] × [height] [format] bitmap over a buffer of our own: `{error: code}`
 * when pdfium can't open the document, `{failure: reason}` when it can't draw the page, else `{pixels}`, the RGBA
 * bytes copied out of the module's heap.
 */
@Suppress("UnusedParameter", "LongParameterList")
private fun drawPage(
    module: JsAny,
    bytes: Int8Array,
    index: Int,
    width: Int,
    height: Int,
    format: Int,
    white: Int,
    flags: Int,
): JsAny =
    js(
        """(function () {
            var p = module.pdfium;
            var heap = p.wasmExports;
            var data = heap.malloc(bytes.length || 1);
            p.HEAPU8.set(new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.length), data);
            var doc = module.FPDF_LoadMemDocument(data, bytes.length, null);
            if (!doc) {
                var code = module.FPDF_GetLastError();
                heap.free(data);
                return { error: code };
            }
            try {
                if (index < 0 || index >= module.FPDF_GetPageCount(doc)) return { error: -1, failure: "No page " + (index + 1) };
                var page = module.FPDF_LoadPage(doc, index);
                if (!page) return { error: -1, failure: "Page " + (index + 1) + " can't be read" };
                var size = width * height * 4;
                var buffer = heap.malloc(size);
                try {
                    var bitmap = module.FPDFBitmap_CreateEx(width, height, format, buffer, width * 4);
                    if (!bitmap) return { error: -1, failure: "Can't draw a page at " + width + " × " + height + " pixels" };
                    module.FPDFBitmap_FillRect(bitmap, 0, 0, width, height, white);
                    module.FPDF_RenderPageBitmap(bitmap, page, 0, 0, width, height, 0, flags);
                    module.FPDFBitmap_Destroy(bitmap);
                    return { error: -1, pixels: new Int8Array(p.HEAPU8.buffer.slice(buffer, buffer + size)) };
                } finally {
                    heap.free(buffer);
                    module.FPDF_ClosePage(page);
                }
            } finally {
                module.FPDF_CloseDocument(doc);
                heap.free(data);
            }
        })()""",
    )

@Suppress("UnusedParameter")
private fun renderFailure(result: JsAny): String? = js("result.failure || null")

@Suppress("UnusedParameter")
private fun pixels(result: JsAny): Int8Array = js("result.pixels")

@Suppress("UnusedParameter")
private fun openError(result: JsAny): Int = js("result.error")

@Suppress("UnusedParameter")
private fun pageCount(result: JsAny): Int = js("result.pages.length")

@Suppress("UnusedParameter")
private fun pageMissing(
    result: JsAny,
    index: Int,
): Boolean = js("result.pages[index] === null")

@Suppress("UnusedParameter")
private fun pageNumbers(
    result: JsAny,
    index: Int,
): JsAny = js("result.pages[index]")

@Suppress("UnusedParameter")
private fun length(numbers: JsAny): Int = js("numbers.length")

@Suppress("UnusedParameter")
private fun numberAt(
    numbers: JsAny,
    index: Int,
): Double = js("numbers[index]")
