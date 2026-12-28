package com.moneymanager.database

import app.cash.sqldelight.ExecutableQuery
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import com.moneymanager.coroutines.runCatchingCancellable

/** The parts of a database that a person is told of, as what takes up space. */
enum class SpacePart {
    /** The files and answers as they came, with their cells. */
    ORIGINALS,
    TRANSACTIONS,
    HISTORY,
    OTHER,
}

private val ORIGINAL_TABLES = listOf("file_blob", "sheet_", "pdf_", "api_response", "api_request")
private val TRANSACTION_TABLES = listOf("ledger_transaction", "transaction_", "record_", "leg", "sub_leg", "void_")
private val HISTORY_TABLES = listOf("change", "decision", "entity_history", "category_version", "transaction_version")

// A table is told by the start of its name: each family above is named for what it holds.
private fun partOf(table: String): SpacePart =
    when {
        ORIGINAL_TABLES.any(table::startsWith) -> SpacePart.ORIGINALS
        HISTORY_TABLES.any(table::startsWith) -> SpacePart.HISTORY
        TRANSACTION_TABLES.any(table::startsWith) -> SpacePart.TRANSACTIONS
        else -> SpacePart.OTHER
    }

private fun <T : Any> Ledger.statement(
    sql: String,
    mapper: (SqlCursor) -> T,
) = object : ExecutableQuery<T>(mapper) {
    override fun <R> execute(mapper: (SqlCursor) -> QueryResult<R>): QueryResult<R> = driver.executeQuery(null, sql, mapper, 0)
}

/** How large the database is, with what tidying it up would give back. */
suspend fun Ledger.sizeBytes(): Long =
    statement("SELECT page_count * page_size FROM pragma_page_count(), pragma_page_size()") { checkNotNull(it.getLong(0)) }.awaitAsOne()

/**
 * The size of each part, the largest first, or null where this platform's SQLite can't say. Empty pages, which tidying
 * gives back, aren't in any part.
 */
suspend fun Ledger.spaceUsed(): List<Pair<SpacePart, Long>>? =
    runCatchingCancellable {
        // dbstat is a virtual table, which the schema's queries can't name.
        statement(
            "SELECT COALESCE(s.tbl_name, d.name), SUM(d.pgsize) FROM dbstat AS d " +
                "LEFT JOIN sqlite_master AS s ON s.name = d.name GROUP BY 1",
        ) { checkNotNull(it.getString(0)) to checkNotNull(it.getLong(1)) }
            .awaitAsList()
            .groupBy { partOf(it.first) }
            .map { [part, tables] -> part to tables.sumOf { it.second } }
            .sortedByDescending { it.second }
    }.getOrNull()

/** Gives back the space that isn't used, in place. A lock refuses it like any write. */
suspend fun Ledger.tidyUp() = compactLedger(gate.driver)

/** Writes a copy of the whole database to [location], in the place of what is there. It can't be this database. */
suspend fun Ledger.saveCopy(location: String) {
    require(store.canonical(location) != this.location) { "That is the database that is open" }
    store.replace(location, image())
}
