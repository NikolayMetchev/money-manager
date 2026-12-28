package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.PdfLineBox
import com.moneymanager.importengineapi.PdfPageContent
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The rows of one sheet as a strategy saw them. A PDF's and a SQLite file's rows are one sheet. */
class SampleSheet(
    val name: String,
    val columns: List<String>,
    /** The cells of each row below the heading. */
    val cells: Map<SourceRow, List<String>>,
    /** For an item of a response, what else a `{` can name. */
    val names: List<String> = emptyList(),
)

/** What one strategy makes of a file, whether or not the file is one of its kind. */
class Sample(
    /** Whether the file is one that the strategy recognises. */
    val fits: Boolean,
    val sheets: List<SampleSheet>,
    /** With its trace: which rule gave what. */
    val output: StrategyOutput,
    /** What the rules read for each row, by where the row is shown. */
    internal val inputs: Map<SourceRow, Row> = emptyMap(),
    /** Where each item of a response is. */
    private val itemPaths: Map<SourceRow, Place.JsonPath> = emptyMap(),
    /** For each table of `rowsFrom`, how many rows of a SQLite file's result name no row of it. */
    val unnamed: Map<String, Int> = emptyMap(),
    /** Where each line of a PDF is on its page, by the page and the line, where that is known. */
    val boxes: Map<SourceRow, PdfLineBox> = emptyMap(),
) {
    internal val traced: Map<SourceRow, RowTrace> by lazy {
        output.trace
            ?.rows
            .orEmpty()
            .flatMap { trace -> trace.rows.map { it to trace } }
            .toMap()
    }

    /** Which column of [row] holds what was read at [place]: a cell of the row, or a field of the item. */
    fun columnOf(
        row: SourceRow,
        place: Place,
    ): Int? {
        val columns = sheets.firstOrNull { row in it.cells }?.columns ?: return null
        return when (place) {
            is Place.Cell -> {
                place.column.takeIf { place.sheet == row.sheet && place.row == row.row && it < columns.size }
            }

            is Place.JsonPath -> {
                val item = itemPaths[row] ?: return null
                if (place.response != item.response) return null
                columns.indexOf(place.path.removePrefix(item.path).removePrefix(".")).takeIf { it >= 0 }
            }
        }
    }
}

/** A table of a SQLite file and its first rows, to look at while its query is written. */
class DatabaseTable(
    val name: String,
    val columns: List<String>,
    val rows: List<List<String>>,
)

/**
 * A file, opened once, so that trying a changed strategy doesn't read again what the change can't touch: a table's rows, a
 * PDF's pages, and a SQLite file's result while its query is the same.
 *
 * Every read throws [IllegalArgumentException] for a file that can't be read as its name says, or a query that SQLite
 * refuses, and [UnsupportedOperationException] where this platform can't read the kind.
 */
class OpenedFile(
    val file: SourceFile,
    private val pdf: PdfReader = PdfReader(),
    private val sqlite: SqliteFiles? = platformSqliteFiles(),
) {
    val kind: FileKind =
        requireNotNull(fileKindOf(file.name)) { """The app doesn't read files called "${file.name}"""" }

    private var tables: List<Table>? = null
    private var pages: List<PdfPageContent>? = null
    private var result: Pair<String, QueryResult>? = null

    /** The tables of a SQLite file. */
    internal suspend fun sqliteTables(): Set<String> {
        val files = sqlite ?: throw UnsupportedOperationException("SQLite files can't be read here")
        return files.open(file.bytes) { it.tables().toSet() }
    }

    /** The tables of a SQLite file with the first [limit] rows of each. */
    suspend fun databaseTables(limit: Int): List<DatabaseTable> {
        val files = sqlite ?: throw UnsupportedOperationException("SQLite files can't be read here")
        return files.open(file.bytes) { opened ->
            opened.tables().map { name ->
                val result = opened.rows(name, limit)
                DatabaseTable(name, result.columns, result.rows.map { row -> row.map { it.orEmpty() } })
            }
        }
    }

    /** The sheets of a CSV, Excel, QIF or OFX file. */
    fun sheets(): List<Table> = tables ?: sheetsOf(kind, file.name, file.bytes).also { tables = it }

    /** A PDF's lines, before anything recognises it. A scan is read again with another layout if [matches] isn't satisfied. */
    suspend fun pages(matches: (List<String>) -> Boolean = { true }): List<PdfPageContent> =
        pages ?: pdf.read(file.bytes, file.typed, matches).also { pages = it }

    private suspend fun query(sql: String): QueryResult =
        result?.takeIf { it.first == sql }?.second ?: run {
            val files = sqlite ?: throw UnsupportedOperationException("SQLite files can't be read here")
            files.open(file.bytes) { it.query(sql) }.also { result = sql to it }
        }

    /**
     * Reads the file with [strategy] alone. [onRow] is told how many rows are done, and of how many. The reading stops when
     * the coroutine is cancelled, so a newer draft can take its place.
     */
    suspend fun sample(
        strategy: Strategy,
        chosen: AccountRecord? = file.account,
        onRow: (done: Int, of: Int) -> Unit = { _, _ -> },
    ): Sample {
        val job = currentCoroutineContext()
        val step = { done: Int, of: Int ->
            job.ensureActive()
            onRow(done, of)
        }
        return when (kind) {
            FileKind.PDF -> pdfSample(strategy, chosen, step)
            FileKind.SQLITE -> databaseSample(strategy, chosen, step)
            else -> tableSample(strategy, chosen, step)
        }
    }

    private fun tableSample(
        strategy: Strategy,
        chosen: AccountRecord?,
        onRow: (Int, Int) -> Unit,
    ): Sample {
        val all = sheets()
        val fitting = all.filter { strategy.fits(it) }
        val lines = mutableListOf<LineTrace>()
        val read =
            fitting.ifEmpty { all }.mapNotNull { table ->
                val heading = strategy.heading(table) ?: strategy.nearestHeading(table) ?: return@mapNotNull null
                table to heading
            }
        val rows = read.flatMap { [table, heading] -> strategy.tableRows(table, heading, traced = lines) }
        val output = strategy.read(rows, chosen, traced = true) { onRow(it, rows.size) }
        val sheets =
            read.map { [table, heading] ->
                SampleSheet(
                    table.sheetName ?: file.name,
                    table.rows[heading].map { it.trim() },
                    table.rows.indices
                        .drop(heading + 1)
                        .filter { index -> table.rows[index].any { it.isNotBlank() } }
                        .associate { SourceRow(table.sheet, it) to table.rows[it] },
                )
            }
        return Sample(fitting.isNotEmpty(), sheets, output.withLines(lines), rows.associateBy { it.rows.single() })
    }

    private suspend fun pdfSample(
        strategy: Strategy,
        chosen: AccountRecord?,
        onRow: (Int, Int) -> Unit,
    ): Sample {
        val pages =
            pages { found ->
                strategy.rowsFromText(found.mapIndexed { index, text -> TextLine(text, 1, index + 1, SourceRow(0, index)) }).isNotEmpty()
            }
        val lines = mutableListOf<LineTrace>()
        val sheet = strategy.pdfSheet(pages, file.name, lines)
        val output = strategy.read(sheet.rows, chosen, traced = true) { onRow(it, sheet.rows.size) }
        val cells = sheet.cells.mapIndexed { index, values -> SourceRow(PDF_SHEET, index) to values }.toMap()
        val inputs = sheet.rows.mapIndexed { index, row -> SourceRow(PDF_SHEET, index) to row }.toMap()
        val boxes =
            pages
                .flatMapIndexed { page, content ->
                    content.lines.mapIndexedNotNull { line, text -> text.box?.let { SourceRow(page, line) to it } }
                }.toMap()
        val sheets = listOf(SampleSheet(file.name, sheet.columns, cells))
        return Sample(strategy.fits(sheet), sheets, output.withLines(lines), inputs, boxes = boxes)
    }

    private suspend fun databaseSample(
        strategy: Strategy,
        chosen: AccountRecord?,
        onRow: (Int, Int) -> Unit,
    ): Sample {
        val query = strategy.query ?: return Sample(false, emptyList(), strategy.read(emptyList(), chosen, traced = true))
        val sheet = strategy.databaseSheet(query(query), file.name)
        val output = strategy.read(sheet.rows, chosen, traced = true) { onRow(it, sheet.rows.size) }
        val fits = strategy.recognise?.kind == FileKind.SQLITE && strategy.fits(sheet.rows)
        val cells = sheet.cells.mapIndexed { index, values -> SourceRow(SQLITE_SHEET, index) to values }.toMap()
        val inputs = sheet.rows.mapIndexed { index, row -> SourceRow(SQLITE_SHEET, index) to row }.toMap()
        val unnamed =
            strategy.rowsFrom.keys
                .associateWith { table ->
                    sheet.rows.count { row -> sheet.databaseRows[row.rows.single()].orEmpty().none { it.table == table } }
                }.filterValues { it > 0 }
        return Sample(fits, listOf(SampleSheet(file.name, sheet.columns, cells)), output, inputs, unnamed = unnamed)
    }
}

private fun StrategyOutput.withLines(lines: List<LineTrace>) =
    StrategyOutput(records, entities, orders, unread, skipped, problems, trace?.plus(Trace(lines = lines)))
