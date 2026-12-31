package com.moneymanager.database

import app.cash.sqldelight.ExecutableQuery
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

// The one place in v2 where hand-written SQL runs: what a person types (`mm sql`) can't be a `.sq` query.

/** What a person's SQL returned: the column names, then each row's values in column order. */
data class SqlResult(
    val columns: List<String>,
    /** Integers are exact numbers and blobs are hex strings. */
    val rows: List<List<JsonElement>>,
    /** The statement had more rows than were asked for. */
    val truncated: Boolean,
)

/** The SQL given isn't one read-only statement, or SQLite rejected it; the message says why. */
class InvalidSqlException(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * Runs one SELECT (or `WITH … SELECT`, or `VALUES`) and returns at most [limit] rows, or all of them when it is null.
 *
 * SQLite itself keeps it read-only: the statement becomes the body of a temporary view, which its grammar only accepts
 * as a select, and the whole run is a transaction that is always rolled back. The view is also how the column names are
 * found, as SQLDelight's cursor has none. The transaction keeps it all on one connection.
 *
 * @throws InvalidSqlException
 */
suspend fun Ledger.runReadOnlySql(
    sql: String,
    limit: Int? = null,
): SqlResult {
    require(limit == null || limit > 0) { "limit must be positive" }
    val statement = singleStatement(sql)
    return try {
        database.transactionWithResult { rollback(driver.queryThroughView(statement, limit)) }
    } catch (expectedFailure: Exception) {
        if (expectedFailure is CancellationException) throw expectedFailure
        // The drivers' own SQLite exceptions (JDBC's, SQLiter's) have no common type.
        val message = expectedFailure.message ?: expectedFailure.toString()
        throw InvalidSqlException(message + driver.tableHint(message), expectedFailure)
    }
}

/** A guessed table name is the commonest mistake, so name the close matches, or else every table. */
private suspend fun SqlDriver.tableHint(message: String): String {
    val wanted =
        NO_SUCH_TABLE
            .find(message)
            ?.groupValues
            ?.get(1)
            ?.substringAfterLast('.')
            ?.lowercase() ?: return ""
    val tables =
        rows("SELECT name FROM sqlite_master WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite_%' ORDER BY name") {
            checkNotNull(it.getString(0))
        }
    val close = tables.filter { it.lowercase() in wanted || wanted in it.lowercase() }
    return if (close.isNotEmpty()) "\nDid you mean: ${close.joinToString()}?" else "\nTables: ${tables.joinToString()}"
}

private val NO_SUCH_TABLE = Regex("no such table: (\\S+)", RegexOption.IGNORE_CASE)

// A query of SQLDelight's own, as only awaitAsList reads a cursor right whether the driver is blocking or not.
private suspend fun <T : Any> SqlDriver.rows(
    sql: String,
    read: (SqlCursor) -> T,
): List<T> {
    val driver = this
    return object : ExecutableQuery<T>(read) {
        override fun <R> execute(mapper: (SqlCursor) -> QueryResult<R>): QueryResult<R> = driver.executeQuery(null, sql, mapper, 0)
    }.awaitAsList()
}

private suspend fun SqlDriver.queryThroughView(
    statement: String,
    limit: Int?,
): SqlResult {
    try {
        execute(null, "${READ_ONLY_VIEW_PREFIX}$statement", 0).await()
    } catch (expectedRejection: Exception) {
        if (expectedRejection is CancellationException) throw expectedRejection
        throw InvalidSqlException(
            "SQLite refused the statement (only a single SELECT is allowed): ${expectedRejection.message}",
            expectedRejection,
        )
    }
    val columns = rows("SELECT name FROM pragma_table_info('$VIEW', 'temp') ORDER BY cid") { checkNotNull(it.getString(0)) }
    // Each value comes with its storage class, so it's read as what it is rather than as the column's affinity.
    val cells =
        columns.joinToString(", ") { name ->
            val column = "\"" + name.replace("\"", "\"\"") + "\""
            "typeof($column), CASE WHEN typeof($column) = 'blob' THEN hex($column) ELSE $column END"
        }
    val bound = limit?.let { " LIMIT ${it + 1L}" }.orEmpty()
    val rows =
        rows("SELECT $cells FROM temp.$VIEW$bound") { cursor ->
            List(columns.size) { index ->
                val value = 2 * index + 1
                when (cursor.getString(value - 1)) {
                    "integer" -> JsonPrimitive(cursor.getLong(value))
                    "real" -> JsonPrimitive(cursor.getDouble(value))
                    "null" -> JsonNull
                    else -> JsonPrimitive(cursor.getString(value))
                }
            }
        }
    val truncated = limit != null && rows.size > limit
    return SqlResult(columns, if (truncated) rows.take(limit) else rows, truncated)
}

private const val VIEW = "mm_read_only_sql"
private const val READ_ONLY_VIEW_PREFIX = "CREATE TEMP VIEW $VIEW AS "

internal fun safeSqlForLog(sql: String): String =
    when {
        sql.startsWith(READ_ONLY_VIEW_PREFIX) -> "${READ_ONLY_VIEW_PREFIX}<user SQL>"
        "FROM temp.$VIEW" in sql -> "SELECT <user columns> FROM temp.$VIEW"
        else -> sql
    }

/**
 * [sql] without its trailing `;`, or an [InvalidSqlException] when a `;` is followed by another statement. The drivers
 * would run, or silently drop, whatever follows the first statement, so it's refused up front. Quotes and comments are
 * skipped, so a `;` inside them is just text.
 */
internal fun singleStatement(sql: String): String {
    // Past whatever was found at [found] (its [length] characters), or the end when it wasn't found.
    fun after(
        found: Int,
        length: Int,
    ): Int = if (found < 0) sql.length else found + length
    var index = 0
    var end = -1
    while (index < sql.length) {
        val char = sql[index]
        index =
            when {
                sql.startsWith("--", index) -> {
                    after(sql.indexOf('\n', index), 1)
                }

                sql.startsWith("/*", index) -> {
                    after(sql.indexOf("*/", index + 2), 2)
                }

                // Empty statements after the first are harmless; anything else is a second statement.
                end >= 0 && !char.isWhitespace() && char != ';' -> {
                    throw InvalidSqlException("Only one statement is allowed")
                }

                char == ';' -> {
                    if (end < 0) end = index
                    index + 1
                }

                // A doubled quote is an escaped one: the next pass reopens it.
                char == '\'' || char == '"' || char == '`' -> {
                    after(sql.indexOf(char, index + 1), 1)
                }

                char == '[' -> {
                    after(sql.indexOf(']', index + 1), 1)
                }

                else -> {
                    index + 1
                }
            }
    }
    val statement = (if (end < 0) sql else sql.substring(0, end)).trim()
    if (statement.isEmpty()) throw InvalidSqlException("No SQL statement given")
    return statement
}
