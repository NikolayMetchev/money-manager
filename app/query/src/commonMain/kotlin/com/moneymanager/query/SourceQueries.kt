package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import kotlin.time.Instant

enum class SourceKind { FILE, DOWNLOAD, CATALOGUE, TYPED }

data class SourceSummary(
    val id: Long,
    val kind: SourceKind,
    /** The file's name or the connection's; empty for what a person typed. */
    val name: String,
    val producedAt: String,
    val strategy: String?,
    val institution: String?,
    val comparison: String?,
    val removed: Boolean,
    val records: Long,
    /** Rows or items that couldn't be read. */
    val unread: Long,
    /** The first and last date that its records cover. */
    val firstDate: String?,
    val lastDate: String?,
)

/** One request of a download. Its body is null if it wasn't kept, as that of a login never is. */
data class SourceRequest(
    val method: String,
    val url: String,
    val response: String?,
    val requestedAt: Instant = Instant.DISTANT_PAST,
    val respondedAt: Instant? = null,
    /** Only those that are known to hold no secret are kept. */
    val headers: List<Pair<String, String>> = emptyList(),
)

/** What became of a row, to list only those. */
enum class RowFilter {
    ALL,

    /** It couldn't be read. */
    UNREAD,

    /** It is part of a payment. */
    PAYMENT,

    /** It isn't counted yet. */
    WAITING,

    /** Nothing was made of it. */
    NOTHING,
}

/** What one record of a row became. */
data class RowOutcome(
    val line: Long,
    val record: Long,
    val transaction: Long?,
    /** Why the record isn't counted yet. */
    val setAside: String?,
)

data class SourceRowEntry(
    val sheet: Long,
    val row: Long,
    val error: String?,
    val cells: List<String>,
    val outcomes: List<RowOutcome>,
    /** The column of each of [cells]: an empty cell isn't there. */
    val cellColumns: List<Long> = emptyList(),
)

/** Rows of every sheet. */
const val ANY_SHEET: Long = -1

/** A row of a source, to read the following ones from. */
data class RowPosition(
    val sheet: Long,
    val row: Long,
)

/** A row of a file, or an item of a download, to open its source at. */
sealed interface SourceSpot {
    /** A row of a file. Of a download it is the item of the response, both counted in the order that they came. */
    data class Row(
        val position: RowPosition,
    ) : SourceSpot

    data class Item(
        val request: Long,
        val path: String,
    ) : SourceSpot
}

/** The Sources place: what has the app been told, and by whom? */
class SourceQueries(
    private val database: LedgerDatabase,
) {
    suspend fun outcomes(source: Long): ItemOutcomes =
        database.transactionWithResult {
            val records =
                database.read.queriesQueries
                    .itemPayments(source)
                    .awaitAsList()
            ItemOutcomes(
                records.filter { it.transaction_id != 0L }.associate { (it.request_id to it.path) to it.transaction_id },
                records.filter { it.set_aside.isNotEmpty() }.associate { (it.request_id to it.path) to it.set_aside },
                database.read.queriesQueries
                    .itemsUnread(source)
                    .awaitAsList()
                    .associate { (it.request_id to it.path) to it.reason },
                database.read.queriesQueries
                    .itemsThatAreOrders(source)
                    .awaitAsList()
                    .mapTo(mutableSetOf()) { it.request_id to it.json_path },
                database.read.queriesQueries
                    .itemFacts(source)
                    .awaitAsList()
                    .mapTo(mutableSetOf()) { it.request_id to it.path },
            )
        }

    suspend fun name(source: Long): String? =
        database.read.queriesQueries
            .sourceList(Long.MAX_VALUE, source, 1)
            .awaitAsOneOrNull()
            ?.name

    suspend fun sourceKey(source: Long): String =
        database.read.sourceLifecycleQueries
            .sourceKey(source)
            .awaitAsOne()

    suspend fun sourceName(source: Long): String = database.sourcePlacings(source)[source].orEmpty().displayName(name(source).orEmpty())

    suspend fun originalFile(source: Long): ByteArray? =
        database.read.filesQueries
            .originalFile(source)
            .awaitAsOneOrNull()

    suspend fun comparisonName(source: Long): String? =
        database.read.queriesQueries
            .sourceComparisons()
            .awaitAsList()
            .firstOrNull { it.source_id == source }
            ?.name

    suspend fun downloadConnection(source: Long): Long? =
        database.read.downloadsQueries
            .downloadOfSource(source)
            .awaitAsOneOrNull()
            ?.connection_id

    suspend fun downloadsForConnection(connection: Long): List<Long> =
        database.read.strategiesQueries
            .downloadsForConnection(connection)
            .awaitAsList()

    suspend fun requestIds(source: Long): List<Long> =
        database.read.downloadsQueries
            .requestIds(source)
            .awaitAsList()

    suspend fun keptDownload(source: Long): KeptDownload? =
        database.read.downloadsQueries
            .downloadsToReadAgain()
            .awaitAsList()
            .firstOrNull { it.source_id == source }
            ?.let { KeptDownload(it.connection_id, it.download_key, it.produced_at) }

    /** Newest first, up to [limit] sources added before the one with id [before]. */
    suspend fun list(
        limit: Int,
        before: Long = Long.MAX_VALUE,
    ): List<SourceSummary> = sources(before, only = 0, limit = limit.toLong())

    internal suspend fun require(id: Long): SourceSummary = sources(Long.MAX_VALUE, only = id, limit = 1).single()

    private suspend fun sources(
        before: Long,
        only: Long,
        limit: Long,
    ): List<SourceSummary> {
        val rows =
            database.read.queriesQueries
                .sourceList(before, only, limit)
                .awaitAsList()
        val places = if (rows.any { it.is_file }) database.sourcePlacings(only) else emptyMap()
        return rows.map {
            SourceSummary(
                it.id,
                when {
                    it.is_file -> SourceKind.FILE
                    it.is_download -> SourceKind.DOWNLOAD
                    it.is_catalogue -> SourceKind.CATALOGUE
                    else -> SourceKind.TYPED
                },
                places[it.id].orEmpty().displayName(it.name),
                it.produced_at,
                it.strategy.ifEmpty { null },
                it.institution.ifEmpty { null },
                it.comparison.ifEmpty { null },
                it.removed,
                it.records,
                it.unread,
                it.first_date.ifEmpty { null },
                it.last_date.ifEmpty { null },
            )
        }
    }

    /** Everything the app has been told, but the catalogue's lists. */
    suspend fun listing(): SourceList = database.transactionWithResult { database.sourceList() }

    /** Null if there is no such source. */
    suspend fun overview(id: Long): SourceOverview? = database.transactionWithResult { database.sourceOverview(id) }

    /** The days that the sources in use cover, for one's own accounts. */
    suspend fun coverage(): SourceCoverage = database.transactionWithResult { database.sourceCoverageNow() }

    /** The names of a sheet's columns, by their number. */
    suspend fun columns(
        source: Long,
        sheet: Long,
    ): Map<Long, String> =
        database.read.filesQueries
            .columns(source, sheet)
            .awaitAsList()
            .associate { it.column_number to it.name }

    /** The sheets of a file with their names, in order. A file that is no workbook has one, or none if nothing read it. */
    suspend fun sheets(source: Long): List<Pair<Long, String>> =
        database.read.filesQueries
            .sheets(source)
            .awaitAsList()
            .map { it.sheet to it.name }

    /** Up to [limit] of the values that a column holds, in order, the empty one first if some row has none. */
    suspend fun columnValues(
        source: Long,
        sheet: Long,
        column: Long,
        words: String,
        limit: Int,
    ): List<String> =
        database.transactionWithResult {
            val queries = database.read.queriesQueries
            val empty = words.isBlank() && queries.columnHasEmpty(source, sheet, column).awaitAsOne()
            listOfNotNull("".takeIf { empty }) +
                queries.columnValues(source, sheet, column, words.trim(), limit.toLong()).awaitAsList()
        }

    /** What a download asked, in order, with the answer that was kept. */
    suspend fun requests(source: Long): List<SourceRequest> =
        database.transactionWithResult {
            database.read.downloadsQueries.storedDownloadRequests(source).awaitAsList().map { request ->
                readRequest(request.id, request.method, request.url, request.json, request.requested_at, request.responded_at)
            }
        }

    suspend fun request(
        source: Long,
        id: Long,
    ): SourceRequest? =
        database.transactionWithResult {
            database.read.downloadsQueries.storedDownloadRequest(source, id).awaitAsOneOrNull()?.let {
                readRequest(id, it.method, it.url, it.json, it.requested_at, it.responded_at)
            }
        }

    private suspend fun readRequest(
        id: Long,
        method: String,
        url: String,
        response: String?,
        requestedAt: Long,
        respondedAt: Long?,
    ): SourceRequest =
        SourceRequest(
            method,
            url,
            response,
            Instant.fromEpochMilliseconds(requestedAt),
            respondedAt?.let { Instant.fromEpochMilliseconds(it) },
            database.read.downloadsQueries
                .requestHeaders(id)
                .awaitAsList()
                .map { it.name to it.header_value },
        )

    /** Why a download went wrong, in words that hold no secret. */
    suspend fun downloadErrors(source: Long): List<String> =
        database.read.downloadsQueries
            .downloadErrors(source)
            .awaitAsList()

    /** A file's rows in order, up to [limit] of them after [after], each with what became of it. */
    suspend fun rows(
        source: Long,
        limit: Int,
        after: RowPosition = RowPosition(-1, -1),
    ): List<SourceRowEntry> =
        database.transactionWithResult {
            database.read.queriesQueries.sourceRows(source, after.sheet, after.row, limit.toLong()).awaitAsList().map {
                entry(source, it.sheet, it.row_number, it.error)
            }
        }

    /**
     * The first [limit] rows of a file that are [filter] and hold [words] in some cell, without the row that only names
     * the columns. With [sheet], only those of that sheet. Each column of [values] holds one of its values, of which the
     * empty one stands for an empty cell. Only those [after] a row are read.
     */
    suspend fun rowsShown(
        source: Long,
        limit: Int,
        filter: RowFilter,
        words: String,
        sheet: Long = ANY_SHEET,
        values: Map<Long, Set<String>> = emptyMap(),
        after: RowPosition = RowPosition(-1, -1),
    ): List<SourceRowEntry> =
        database.transactionWithResult {
            val narrowed = values.filterValues { it.isNotEmpty() }
            val empty = narrowed.filterValues { "" in it }.keys
            database.read.queriesQueries
                .sourceRowsShown(
                    source = source,
                    sheet = after.sheet,
                    row = after.row,
                    outcome = filter.name,
                    words = words.trim(),
                    only_sheet = sheet,
                    narrowed = narrowed.size.toLong(),
                    ticked = narrowed.flatMap { [column, ticked] -> ticked.filter { it.isNotEmpty() }.map { "$column:$it" } },
                    may_be_empty = empty.size.toLong(),
                    empty_columns = empty,
                    size = limit.toLong(),
                ).awaitAsList()
                .map { entry(source, it.sheet, it.row_number, it.error) }
        }

    private suspend fun entry(
        source: Long,
        sheet: Long,
        row: Long,
        error: String,
    ): SourceRowEntry {
        val queries = database.read.queriesQueries
        val cells = queries.rowCellsForLine(source, sheet, row).awaitAsList()
        return SourceRowEntry(
            sheet,
            row,
            error.ifEmpty { null },
            cells.map { it.cell_text },
            queries.rowOutcomes(source, sheet, row).awaitAsList().map {
                RowOutcome(it.line, it.record, it.transaction_id.takeIf { id -> id != 0L }, it.set_aside.ifEmpty { null })
            },
            cells.map { it.column_number },
        )
    }
}

data class KeptDownload(
    val connection: Long,
    val key: String,
    val producedAt: String,
)

/** What became of one place in one response. */
class ItemOutcomes(
    val payments: Map<Pair<Long, String>, Long>,
    val waiting: Map<Pair<Long, String>, String>,
    val unread: Map<Pair<Long, String>, String>,
    val orders: Set<Pair<Long, String>>,
    val facts: Set<Pair<Long, String>>,
)
