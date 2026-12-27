package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase

/** Where on its page a line is, in hundredths of a point from the top left corner. */
data class PageBox(
    val left: Long,
    val top: Long,
    val right: Long,
    val bottom: Long,
)

/** A line of text that was read from a page. */
data class PageLine(
    val number: Long,
    val text: String,
    /** Null for a line with no known place, as a typed one. */
    val box: PageBox?,
    /** A cell that was used came from it. */
    val used: Boolean,
)

/** One page of a PDF, with the text that was read from it. */
data class PdfPlace(
    /** Counted from 0. */
    val page: Long,
    /** PARSED, OCR or TYPED. */
    val method: String,
    val lines: List<PageLine>,
)

/** The pages of the PDFs that are kept, as Why shows them. */
class PdfQueries(
    private val database: LedgerDatabase,
) {
    /**
     * The page of the row [row] that the cells in [used] were found on, or else the page of the row's first cell. Null if
     * the sheet was not made from a PDF's lines.
     */
    suspend fun place(
        source: Long,
        sheet: Long,
        row: Long,
        used: Set<Long>,
    ): PdfPlace? =
        database.transactionWithResult {
            val found =
                database.read.queriesQueries
                    .pdfRowLines(source, sheet, row)
                    .awaitAsList()
            val reading =
                found.firstOrNull()?.reading_id
                    ?: database.read.filesQueries
                        .pdfSheetReading(source, sheet)
                        .awaitAsOneOrNull()
                    ?: return@transactionWithResult null
            val marked = found.filter { it.column_number in used }
            val page = (marked.firstOrNull() ?: found.firstOrNull())?.page ?: 0L
            val numbers = marked.filter { it.page == page }.map { it.line }.toSet()
            val method =
                database.read.filesQueries
                    .pdfPages(reading)
                    .awaitAsList()
                    .firstOrNull { it.page == page }
                    ?.method
                    .orEmpty()
            val lines =
                database.read.queriesQueries.pdfPageLines(reading, page).awaitAsList().map {
                    val box = PageBox(it.left_edge, it.top_edge, it.right_edge, it.bottom_edge).takeIf { box -> box.left >= 0 }
                    PageLine(it.line, it.text, box, it.line in numbers)
                }
            PdfPlace(page, method, lines)
        }

    /** How many pages were read of a file, by its last reading. */
    suspend fun pageCount(source: Long): Int =
        database.transactionWithResult {
            val reading = reading(source) ?: return@transactionWithResult 0
            database.read.filesQueries
                .pdfPages(reading)
                .awaitAsList()
                .size
        }

    /** The page at [index], counted from 0, with its text. Null if there is none. */
    suspend fun page(
        source: Long,
        index: Int,
    ): PdfPlace? =
        database.transactionWithResult {
            val reading = reading(source) ?: return@transactionWithResult null
            val page =
                database.read.filesQueries
                    .pdfPages(reading)
                    .awaitAsList()
                    .getOrNull(index) ?: return@transactionWithResult null
            val lines =
                database.read.queriesQueries.pdfPageLines(reading, page.page).awaitAsList().map {
                    val box = PageBox(it.left_edge, it.top_edge, it.right_edge, it.bottom_edge).takeIf { box -> box.left >= 0 }
                    PageLine(it.line, it.text, box, used = false)
                }
            PdfPlace(page.page, page.method, lines)
        }

    /** The reading that the rows were made of, or else the latest, as of a file that nothing recognised. */
    private suspend fun reading(source: Long): Long? =
        database.read.filesQueries
            .pdfSheetReading(source, 0)
            .awaitAsOneOrNull()
            ?: database.read.queriesQueries
                .latestPdfReading(source)
                .awaitAsOneOrNull()

    /** The first bytes of the file in hexadecimal, or null if it isn't kept. */
    suspend fun start(source: Long): String? =
        database.read.queriesQueries
            .fileStart(source)
            .awaitAsOneOrNull()

    /** The file as it arrived. */
    suspend fun bytes(source: Long): ByteArray? =
        database.read.filesQueries
            .originalFile(source)
            .awaitAsOneOrNull()
}
