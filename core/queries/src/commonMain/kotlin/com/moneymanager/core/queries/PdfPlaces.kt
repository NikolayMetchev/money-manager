package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase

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
    private val database: MoneyManagerDatabase,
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
            val found = database.queriesQueries.pdfRowLines(source, sheet, row).awaitAsList()
            val reading =
                found.firstOrNull()?.reading_id
                    ?: database.filesQueries.pdfSheetReading(source, sheet).awaitAsOneOrNull()
                    ?: return@transactionWithResult null
            val marked = found.filter { it.column_number in used }
            val page = (marked.firstOrNull() ?: found.firstOrNull())?.page ?: 0L
            val numbers = marked.filter { it.page == page }.map { it.line }.toSet()
            val method =
                database.filesQueries
                    .pdfPages(reading)
                    .awaitAsList()
                    .firstOrNull { it.page == page }
                    ?.method
                    .orEmpty()
            val lines =
                database.queriesQueries.pdfPageLines(reading, page).awaitAsList().map {
                    val box = PageBox(it.left_edge, it.top_edge, it.right_edge, it.bottom_edge).takeIf { box -> box.left >= 0 }
                    PageLine(it.line, it.text, box, it.line in numbers)
                }
            PdfPlace(page, method, lines)
        }

    /** The file as it arrived. */
    suspend fun bytes(source: Long): ByteArray? = database.filesQueries.originalFile(source).awaitAsOneOrNull()
}
