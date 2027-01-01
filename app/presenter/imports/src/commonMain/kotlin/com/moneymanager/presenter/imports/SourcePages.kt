package com.moneymanager.presenter.imports

import com.moneymanager.csvimporter.platformSqliteFiles
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.Device
import com.moneymanager.importdirectory.typedPages
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.momentText
import com.moneymanager.query.ANY_SHEET
import com.moneymanager.query.CheckQueries
import com.moneymanager.query.PdfPlace
import com.moneymanager.query.PdfQueries
import com.moneymanager.query.RowFilter
import com.moneymanager.query.RowPosition
import com.moneymanager.query.SourceKind
import com.moneymanager.query.SourceList
import com.moneymanager.query.SourceOverview
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.SourceRowEntry
import com.moneymanager.query.SourceSpot
import com.moneymanager.query.SourceState
import kotlin.time.Instant

/** What the page of one source shows above its content. */
data class SourcePage(
    val overview: SourceOverview,
    val facts: List<String>,
    /** How much it gave. */
    val answer: String,
    val verdict: List<VerdictLine>,
    val history: List<SourceHistoryLine>,
    /** For a file that isn't added: why, and what can be done. */
    val unread: UnreadFile? = null,
    /** Whether it is a PDF, whose text a person can correct. */
    val pdf: Boolean = false,
    /** Whether it is a PDF that gave no payment, which can be typed as a payslip or P60. */
    val typedAsPay: Boolean = false,
    /** Why its download went wrong, to copy. */
    val errors: List<String> = emptyList(),
)

/** A change to a source, which leads to the page of that change. */
data class SourceHistoryLine(
    val change: Long,
    val says: String,
)

/** A row of a file, as it is listed with what became of it. */
data class RowLine(
    val position: RowPosition,
    val number: String,
    /** Each value with the name of its column. */
    val values: List<Pair<String, String>>,
    val became: String,
    /** The payment it became, if it is one. */
    val transaction: Long?,
    val unread: Boolean,
    /** What it is in the comparison that the file is of, to open it there. */
    val event: ComparedEventRef? = null,
    /** Each value by the number of its column: an empty cell isn't there. */
    val cells: Map<Long, String> = emptyMap(),
)

/** The reading side of the Sources place. */
class SourcePages(
    private val database: LedgerDatabase,
    folderSources: FolderSources? = null,
    private val device: () -> Device,
) {
    /** The folders that are looked through. */
    val folders = FolderPages(database, device, folderSources)

    private val sources = SourceQueries(database)
    private val pdfs = PdfQueries(database)
    private val sqlite = platformSqliteFiles()
    private val unreadFiles = UnreadFiles(database)

    /** The files that aren't added and that a strategy can read now. */
    suspend fun nowRead(list: SourceList): List<NowRead> = unreadFiles.nowRead(list)

    /** The text of a PDF to correct, starting from [draft] where a person has typed and not saved. */
    suspend fun typing(
        id: Long,
        draft: Map<Int, List<String>>? = null,
    ): Typing? {
        val source = sources.overview(id)?.source ?: return null
        return database.typingOf(source, draft ?: database.typedPages(id))
    }

    suspend fun list(): SourceList = sources.listing().copy(installation = device().installation)

    suspend fun coverage(): CoverageData =
        CoverageData(
            sources.coverage(),
            CheckQueries(database).statementBalances(),
            database.repositories.assets
                .assets()
                .associate { it.symbol to (it.decimals?.toInt() ?: 0) },
        )

    /** Null if it is gone, as when it was erased. */
    suspend fun source(id: Long): SourcePage? {
        val overview = sources.overview(id) ?: return null
        val source = overview.source
        val facts =
            listOfNotNull(
                source.strategy?.let { "Read with $it" },
                source.startedAt?.let { "Downloaded ${momentText(it)}" },
                coveredDays(source.firstDate, source.lastDate),
                "Added ${date(source.addedAt)}${source.device?.let { ", on $it" }.orEmpty()}"
                    .takeIf { source.state != SourceState.NOT_ADDED },
                database.typedPages(id).keys.sorted().takeIf { it.isNotEmpty() }?.let { pages ->
                    "Typed by hand: page${if (pages.size == 1) "" else "s"} ${pages.joinToString { "${it + 1}" }}"
                },
            )
        val answer =
            when {
                source.state == SourceState.NOT_ADDED -> "Nothing of it is added"
                source.state == SourceState.REMOVED -> "It is removed, so nothing of it counts"
                overview.onlyHere == 0L -> "${count(overview.payments, "payment")}, all said by another source too"
                else -> "${count(overview.payments, "payment")}. ${overview.onlyHere} of them nobody else says"
            }
        val unread = if (source.kind == SourceKind.FILE && source.state == SourceState.NOT_ADDED) unreadFiles.of(source) else null
        val pdf = source.kind == SourceKind.FILE && pdfs.start(id)?.startsWith(PDF_START) == true
        return SourcePage(
            overview,
            facts,
            answer,
            unread?.let { listOf(VerdictLine(if (it.readable) Standing.NOT_CHECKED else Standing.DIFFERS, it.says)) }
                ?: verdict(overview),
            overview.history.map {
                SourceHistoryLine(it.change, "${ACTIONS[it.action] ?: it.action} on ${date(it.happenedAt)}, on ${it.device}")
            },
            unread,
            pdf = pdf,
            typedAsPay = pdf && source.state != SourceState.REMOVED && overview.payments == 0L,
            errors = if (source.kind == SourceKind.DOWNLOAD) sources.downloadErrors(id) else emptyList(),
        )
    }

    private suspend fun verdict(overview: SourceOverview): List<VerdictLine> {
        val source = overview.source
        val errors =
            if (source.kind == SourceKind.DOWNLOAD) {
                sources.downloadErrors(source.id).map { VerdictLine(Standing.DIFFERS, it) }
            } else {
                emptyList()
            }
        if (source.state != SourceState.IN_USE) {
            val says = if (source.state == SourceState.REMOVED) "Removed" else "Not added yet"
            return errors + VerdictLine(Standing.NOT_CHECKED, says)
        }
        val rows =
            if (source.unread > 0) {
                VerdictLine(Standing.DIFFERS, "${count(source.unread, "row")} can't be read")
            } else {
                val what = if (source.kind == SourceKind.DOWNLOAD) "item" else "row"
                VerdictLine(Standing.AGREES, "Every $what was read")
            }
        val accounts = overview.accounts.map { it.name }.toSet()
        val checks = CheckQueries(database).statementBalances().filter { it.account in accounts }
        val balances =
            checks.map { check ->
                when {
                    check.breaks.isNotEmpty() -> {
                        VerdictLine(Standing.DIFFERS, "A balance of ${check.account} doesn't agree")
                    }

                    check.unreconciled != null -> {
                        VerdictLine(Standing.UNEXPLAINED, "A balance of ${check.account} is unreconciled")
                    }

                    else -> {
                        VerdictLine(Standing.AGREES, "The balances of ${check.account} agree")
                    }
                }
            }
        return errors + rows + balances
    }

    /**
     * The first [limit] rows of a file that are [filter] and hold [words] in some cell, in order, of one [sheet] or of all.
     * Each column of [values] holds one of its ticked values.
     */
    suspend fun rows(
        source: Long,
        limit: Int,
        filter: RowFilter = RowFilter.ALL,
        words: String = "",
        sheet: Long = ANY_SHEET,
        values: Map<Long, Set<String>> = emptyMap(),
        after: Long = -1,
    ): List<RowLine> {
        // A row is after another of the same sheet only when one sheet is asked for.
        val from = if (sheet == ANY_SHEET) RowPosition(-1, -1) else RowPosition(sheet, after)
        val rows = sources.rowsShown(source, limit, filter, words, sheet, values, from)
        if (rows.isEmpty() && sources.rows(source, 1).isEmpty()) {
            if (filter != RowFilter.ALL) return emptyList()
            return unreadSheets(source)
                .filter { sheet == ANY_SHEET || it.first.sheet == sheet }
                .flatMap { it.second }
                .filter { it.holds(words, values) && it.position.row > from.row }
                .take(limit)
        }
        val columns = rows.map { it.sheet }.distinct().associateWith { sources.columns(source, it) }
        val compared = comparedRows(source, rows)
        return rows.map { row ->
            val line = line(row, columns.getValue(row.sheet))
            val [says, event] = compared[row.sheet to row.row] ?: return@map line
            line.copy(became = says, event = event)
        }
    }

    private suspend fun unreadSheets(source: Long): List<Pair<SheetTab, List<RowLine>>> {
        val name = sources.overview(source)?.source?.name ?: return emptyList()
        val bytes = pdfs.bytes(source) ?: return emptyList()
        return rawSheets(name, bytes)
    }

    /**
     * The rows of one sheet of a file under its columns, narrowed as [rows] is. With no [sheet] it is the one that holds
     * the first row like these, so that what can't be read is seen at once. Only the rows [after] one are listed.
     */
    suspend fun fileRows(
        source: Long,
        limit: Int,
        filter: RowFilter = RowFilter.ALL,
        words: String = "",
        sheet: Long? = null,
        values: Map<Long, Set<String>> = emptyMap(),
        after: Long = -1,
    ): FileRows {
        val read = sources.sheets(source).map { SheetTab(it.first, it.second) }
        val sheets = read.ifEmpty { unreadSheets(source).map { it.first } }
        val shownSheet =
            sheet
                ?: rows(source, 1, filter, words).firstOrNull()?.position?.sheet
                ?: sheets.firstOrNull()?.sheet
                ?: 0
        val rows = rows(source, limit + 1, filter, words, shownSheet, values, after)
        val names = if (read.isEmpty()) emptyMap() else sources.columns(source, shownSheet)
        return FileRows(sheets, shownSheet, gridColumns(names, rows.take(limit)), rows.take(limit), rows.size > limit)
    }

    /** Up to [limit] of the values that a column holds, to tick among. */
    suspend fun columnValues(
        source: Long,
        sheet: Long,
        column: Long,
        words: String,
        limit: Int,
    ): List<String> {
        if (sources.sheets(source).isNotEmpty()) return sources.columnValues(source, sheet, column, words, limit)
        return unreadSheets(source)
            .asSequence()
            .filter { it.first.sheet == sheet }
            .flatMap { it.second }
            .map { it.cells[column].orEmpty() }
            .filter { it.contains(words.trim(), ignoreCase = true) }
            .distinct()
            .sorted()
            .take(limit)
            .toList()
    }

    /** The items of a download with what became of each, narrowed as the rows of a file are. */
    suspend fun items(
        source: Long,
        limit: Int,
        filter: RowFilter = RowFilter.ALL,
        words: String = "",
        skip: Int = 0,
    ): List<ItemLine> = database.itemLines(source, limit, filter, words, skip)

    /** Where [spot] is among all the items of a download, counted from 0. */
    suspend fun itemIndex(
        source: Long,
        spot: SourceSpot,
    ): Int? = database.itemIndex(source, spot)

    /** The sources of [ids] as files, to save: a file as it came, a download as its requests and responses. */
    suspend fun exported(ids: List<Long>): List<ExportedSource> = database.exportedSources(ids)

    /** What became of the rows of a file of a comparison, which don't become payments unless one is counted. */
    private suspend fun comparedRows(
        source: Long,
        rows: List<SourceRowEntry>,
    ): Map<Pair<Long, Long>, Pair<String, ComparedEventRef>> {
        val name =
            sources.comparisonName(source) ?: return emptyMap()
        val report = CheckQueries(database).comparison(name)
        val ignored = report.ignored.mapTo(mutableSetOf()) { it.record }
        val adopted = report.adopted.mapTo(mutableSetOf()) { it.record }
        val compared = report.compared
        val only = compared.onlyTheirs.groupBy { it.movement }
        val paired = compared.pairs.flatMapTo(mutableSetOf()) { pair -> pair.theirs.map { it.movement } }
        val notCompared = report.notCompared.mapTo(mutableSetOf()) { it.record }

        fun says(record: Long): String? {
            val alone = only[record]
            return when {
                record in ignored -> "Ignored"
                record in adopted -> "Counted from theirs"
                alone != null && alone.all { it.id in compared.unknownAssets } -> "In a coin that we never had"
                alone != null -> "Only they have this"
                record in paired -> "Agrees with ours"
                record in notCompared -> "Not compared"
                else -> null
            }
        }
        return rows
            .mapNotNull { row ->
                row.outcomes.firstNotNullOfOrNull { outcome ->
                    says(outcome.record)?.let { (row.sheet to row.row) to (it to ComparedEventRef(name, outcome.record)) }
                }
            }.toMap()
    }

    private fun line(
        row: SourceRowEntry,
        columns: Map<Long, String>,
    ): RowLine {
        val values =
            row.cellColumns.zip(row.cells).map { [column, value] ->
                columns[column].orEmpty().ifEmpty { "Column ${column + 1}" } to value
            }
        val transaction = row.outcomes.firstNotNullOfOrNull { it.transaction }
        val setAside = row.outcomes.firstNotNullOfOrNull { it.setAside }
        val became =
            when {
                row.error != null -> "It couldn't be read: ${row.error}"
                transaction != null -> "A payment"
                setAside != null -> "Not counted yet: $setAside"
                else -> "Nothing was made of it"
            }
        return RowLine(
            RowPosition(row.sheet, row.row),
            "${row.row + 1}",
            values,
            became,
            transaction,
            row.error != null,
            cells = row.cellColumns.zip(row.cells).toMap(),
        )
    }

    /** What a download asked and was answered. */
    suspend fun requests(source: Long): List<RequestLine> = sources.requests(source).map(::requestLine)

    suspend fun request(ref: SourceRequestRef): RequestLine? = sources.request(ref.source, ref.request)?.let(::requestLine)

    /** The ways there are to look at what a file holds, which is told by how it starts. */
    suspend fun views(source: Long): List<ContentView> {
        val start = pdfs.start(source)
        if (start == null) {
            if (sources.downloadConnection(source) == null) {
                return listOf(ContentView.ROWS)
            }
            return listOfNotNull(ContentView.ITEMS.takeIf { items(source, 1).isNotEmpty() }, ContentView.REQUESTS)
        }
        val others =
            listOfNotNull(
                ContentView.PAGES.takeIf { start.startsWith(PDF_START) },
                ContentView.TABLES.takeIf { start.startsWith(SQLITE_START) && sqlite != null },
            )
        // A file that nothing has read has no rows to show before its pages or tables.
        val rows = others.isEmpty() || sources.rows(source, 1).isNotEmpty()
        return listOfNotNull(ContentView.ROWS.takeIf { rows }) + others
    }

    suspend fun pageCount(source: Long): Int = pdfs.pageCount(source)

    suspend fun page(
        source: Long,
        index: Int,
    ): PdfPlace? = pdfs.page(source, index)

    suspend fun fileBytes(source: Long): ByteArray? = pdfs.bytes(source)

    /**
     * The first [limit] rows of the table [name] of a database file, or of its first table if it has none of that name.
     * Null if the file can't be opened here or has no tables.
     */
    suspend fun table(
        source: Long,
        name: String,
        limit: Int,
    ): TableContent? {
        val files = sqlite ?: return null
        val bytes = pdfs.bytes(source) ?: return null
        return files.open(bytes) { file ->
            val tables = file.tables()
            val table = name.takeIf { it in tables } ?: tables.firstOrNull() ?: return@open null
            val result = file.rows(table, limit + 1)
            val rows = result.rows.take(limit).map { row -> result.columns.zip(row.map(String?::orEmpty)) }
            TableContent(tables, table, rows, result.rows.size > limit)
        }
    }

    private fun date(moment: String): String = dateText(day(Instant.parse(moment).toString()))
}

/** "%PDF" and "SQLite format 3" as a file starts with them, in hexadecimal. */
private const val PDF_START = "25504446"
private const val SQLITE_START = "53514C69746520666F726D61742033"

private val ACTIONS =
    mapOf("ADDED" to "Added", "READ_AGAIN" to "Read again", "REMOVED" to "Removed", "RESTORED" to "Restored")
