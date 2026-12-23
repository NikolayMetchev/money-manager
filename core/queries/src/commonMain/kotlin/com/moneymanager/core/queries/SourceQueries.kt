package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase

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
)

/** A row of a source, to read the following ones from. */
data class RowPosition(
    val sheet: Long,
    val row: Long,
)

/** The Sources place: what has the app been told, and by whom? */
class SourceQueries(
    private val database: MoneyManagerDatabase,
) {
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
    ): List<SourceSummary> =
        database.queriesQueries.sourceList(before, only, limit).awaitAsList().map {
            SourceSummary(
                it.id,
                when {
                    it.is_file -> SourceKind.FILE
                    it.is_download -> SourceKind.DOWNLOAD
                    it.is_catalogue -> SourceKind.CATALOGUE
                    else -> SourceKind.TYPED
                },
                it.name,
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

    /** A file's rows in order, up to [limit] of them after [after], each with what became of it. */
    suspend fun rows(
        source: Long,
        limit: Int,
        after: RowPosition = RowPosition(-1, -1),
    ): List<SourceRowEntry> =
        database.transactionWithResult {
            val queries = database.queriesQueries
            queries.sourceRows(source, after.sheet, after.row, limit.toLong()).awaitAsList().map { row ->
                SourceRowEntry(
                    row.sheet,
                    row.row_number,
                    row.error.ifEmpty { null },
                    queries.rowCellsForLine(source, row.sheet, row.row_number).awaitAsList().map { it.cell_text },
                    queries.rowOutcomes(source, row.sheet, row.row_number).awaitAsList().map {
                        RowOutcome(it.line_id, it.record_id, it.transaction_id.takeIf { id -> id != 0L }, it.set_aside.ifEmpty { null })
                    },
                )
            }
        }
}
