package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.PdfLineAddress
import com.moneymanager.importengineapi.PdfLineBox
import com.moneymanager.importengineapi.PdfMethod
import com.moneymanager.importengineapi.PdfPageContent
import com.moneymanager.importengineapi.PdfTextLine
import com.moneymanager.pdf.PdfLineBuilder
import com.moneymanager.pdf.PdfParseException
import com.moneymanager.pdf.PdfReadStep
import com.moneymanager.pdf.PdfRenderer
import com.moneymanager.pdf.PdfTextExtractor
import com.moneymanager.pdf.PdfUnsupportedPlatformException
import com.moneymanager.pdf.createPdfRenderer
import com.moneymanager.pdf.createPdfTextExtractor
import com.moneymanager.pdf.extractPages
import kotlin.math.roundToLong

/** Gets the text out of a PDF: the text it holds, and for a scanned page, OCR where this build has it. */
class PdfReader(
    private val text: PdfTextExtractor = createPdfTextExtractor(),
    private val renderer: PdfRenderer = createPdfRenderer(),
) {
    /**
     * Every page's lines, and how each page's were obtained. A page in [typed] (counted from 0) is what a person typed instead,
     * so a page nothing could read, or read wrongly, can still be imported; if every page is typed, the PDF needn't be readable
     * at all. A scan is read again with another layout when its lines don't satisfy [matches] but are [plausible].
     *
     * [onStep] is told what is being done, as it goes.
     *
     * @throws PdfParseException if the PDF can't be read and nothing was typed.
     */
    suspend fun read(
        bytes: ByteArray,
        typed: Map<Int, List<String>> = emptyMap(),
        plausible: (List<String>) -> Boolean = { true },
        matches: (List<String>) -> Boolean = { true },
        onStep: suspend (PdfReadStep) -> Unit = {},
    ): List<PdfPageContent> {
        onStep(PdfReadStep.Parsing)
        val pages =
            try {
                text.extractPages(
                    bytes,
                    matches = { lines -> matches(lines.map { it.text }) },
                    plausible = { lines -> plausible(lines.map { it.text }) },
                    onStep = onStep,
                )
            } catch (failure: PdfParseException) {
                if (typed.isEmpty()) throw failure
                emptyList()
            } catch (failure: PdfUnsupportedPlatformException) {
                if (typed.isEmpty()) throw failure
                emptyList()
            }
        val heights = if (pages.isEmpty()) emptyList() else renderer.pageSizes(bytes).map { it.height.toDouble() }
        val placed = PdfLineBuilder.buildPlaced(pages).groupBy { it.line.page }
        val count = maxOf(pages.size, (typed.keys.maxOrNull() ?: -1) + 1)
        return List(count) { index ->
            val page = pages.getOrNull(index)
            val typedLines = typed[index]
            when {
                typedLines != null || page == null -> {
                    PdfPageContent(PdfMethod.TYPED, null, typedLines.orEmpty().map { PdfTextLine(it) })
                }

                else -> {
                    val height = heights.getOrNull(index)
                    val ocr = page.readByOcr || (page.tool == null && !page.hasVisibleText)
                    PdfPageContent(
                        if (ocr) PdfMethod.OCR else PdfMethod.PARSED,
                        page.tool ?: if (ocr) OCR else PARSER,
                        placed[page.number].orEmpty().map { line ->
                            val box =
                                height?.let {
                                    val left = (line.left * HUNDREDTHS).roundToLong()
                                    val top = ((it - line.top) * HUNDREDTHS).roundToLong()
                                    PdfLineBox(
                                        left,
                                        top,
                                        maxOf((line.right * HUNDREDTHS).roundToLong(), left + 1),
                                        maxOf(((it - line.bottom) * HUNDREDTHS).roundToLong(), top + 1),
                                    )
                                }
                            PdfTextLine(line.line.text, box)
                        },
                    )
                }
            }
        }
    }

    private companion object {
        const val PARSER = "pdfium"
        const val OCR = "Tesseract"
        const val HUNDREDTHS = 100
    }
}

/**
 * The sheet [Strategy.text] makes of a PDF's pages: a row for each row the text rules made, a column for each name they
 * captured or set, and the line each cell was found on.
 */
internal class PdfSheet(
    val columns: List<String>,
    val cells: List<List<String>>,
    val origins: Map<Place.Cell, PdfLineAddress>,
    /** The rows as the ordinary rules read them, each knowing the file's name as `{@file}`. */
    val rows: List<Row>,
    /** What every row has, for recognising a PDF whose text rules made no row. */
    private val every: Row,
) {
    fun rowsForRecognising() = rows.ifEmpty { listOf(every) }
}

internal fun Strategy.pdfSheet(
    pages: List<PdfPageContent>,
    fileName: String,
    traced: MutableList<LineTrace>? = null,
    sheet: Int = PDF_SHEET,
): PdfSheet {
    val context = Context(mapOf(FILE to Fact(fileName)))
    val lines =
        pages.flatMapIndexed { page, content ->
            content.lines.mapIndexed { line, text -> TextLine(text.text, page + 1, line + 1, SourceRow(page, line)) }
        }
    val made = madeFromText(lines, context, traced)
    val values = made.rows.map { it.every + it.values }
    val columns = (made.rows.flatMap { it.values.keys } + made.rows.flatMap { it.every.keys } + made.every.keys).distinct()
    val cells = values.map { row -> columns.map { row[it]?.value.orEmpty() } }
    val origins =
        buildMap {
            values.forEachIndexed { row, found ->
                columns.forEachIndexed { column, name ->
                    // While the rules run, a line's place is its page and line, as a cell.
                    val line = found[name]?.places?.firstOrNull() as? Place.Cell ?: return@forEachIndexed
                    put(Place.Cell(sheet, row, column), PdfLineAddress(line.sheet, line.row))
                }
            }
        }
    val everyColumns = made.every.keys.toList()
    return PdfSheet(
        columns,
        cells,
        origins,
        cells.mapIndexed { index, row -> TableRow(columns, row, SourceRow(sheet, index), context) },
        TableRow(everyColumns, everyColumns.map { made.every.getValue(it).value }, SourceRow(sheet, 0), context),
    )
}

/** Whether a PDF is one of this strategy's: its text rules captured all of `columns`, and each of `if` holds for a row. */
internal fun Strategy.fits(sheet: PdfSheet): Boolean {
    val recognise = recognise ?: return false
    if (recognise.kind != FileKind.PDF || !sheet.columns.containsAll(recognise.columns)) return false
    return fits(sheet.rowsForRecognising())
}

/** A PDF has one sheet, made from its text. */
internal const val PDF_SHEET = 0
