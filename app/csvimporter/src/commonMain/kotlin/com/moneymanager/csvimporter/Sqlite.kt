package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.DatabaseRow
import kotlinx.serialization.json.Json

/** Opens a copy of a SQLite file's bytes that can't be written to. */
interface SqliteFiles {
    /** @throws IllegalArgumentException if [bytes] aren't a SQLite database. */
    suspend fun <T> open(
        bytes: ByteArray,
        read: suspend (SqliteFile) -> T,
    ): T
}

/** A SQLite file, read only. */
interface SqliteFile {
    /** The file's own tables, by name. */
    suspend fun tables(): List<String> =
        query("SELECT name FROM sqlite_schema WHERE type = 'table' AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\' ORDER BY name")
            .rows
            .map { checkNotNull(it.single()) }

    /**
     * The result of [sql], one `SELECT`. `decimal_ratio(numerator, denominator)` divides exactly.
     *
     * @throws IllegalArgumentException if [sql] isn't one `SELECT`, or SQLite refuses it.
     */
    suspend fun query(sql: String): QueryResult

    /** Every row of [table], as the file holds it. */
    suspend fun rows(table: String): QueryResult = query("SELECT * FROM " + quotedName(table))

    /** The first [limit] rows of [table]. */
    suspend fun rows(
        table: String,
        limit: Int,
    ): QueryResult = query("SELECT * FROM " + quotedName(table) + " LIMIT " + limit)
}

private fun quotedName(name: String) =
    buildString {
        append('"')
        for (char in name) {
            if (char == '"') append(char)
            append(char)
        }
        append('"')
    }

/** A query's result. A cell holding NULL is `null`. */
class QueryResult(
    val columns: List<String>,
    val rows: List<List<String?>>,
)

/** What reads SQLite files here, or `null` where none can be. */
expect fun platformSqliteFiles(): SqliteFiles?

private val SQLITE_HEADER = "SQLite format 3\u0000".encodeToByteArray()
private const val WRITE_VERSION = 18
private const val READ_VERSION = 19
private const val WAL: Byte = 2
private const val LEGACY: Byte = 1

// A checkpointed WAL database has the same bytes as a rollback-journal database. In-memory readers need the latter header.
internal fun sqliteSnapshot(bytes: ByteArray): ByteArray {
    require(bytes.size > READ_VERSION && bytes.copyOf(SQLITE_HEADER.size).contentEquals(SQLITE_HEADER)) {
        "This isn't a SQLite database"
    }
    return if (bytes[WRITE_VERSION] == WAL || bytes[READ_VERSION] == WAL) {
        bytes.copyOf().also {
            it[WRITE_VERSION] = LEGACY
            it[READ_VERSION] = LEGACY
        }
    } else {
        bytes
    }
}

/**
 * [sql] without its trailing `;`, if it is one statement that starts with `SELECT` or `WITH`.
 *
 * @throws IllegalArgumentException otherwise.
 */
internal fun oneSelect(sql: String): String {
    var index = 0
    var end = -1
    while (index < sql.length) {
        val char = sql[index]
        index =
            when {
                sql.startsWith("--", index) -> sql.indexOf('\n', index).let { if (it < 0) sql.length else it + 1 }
                sql.startsWith("/*", index) -> sql.indexOf("*/", index + 2).let { if (it < 0) sql.length else it + 2 }
                end >= 0 && !char.isWhitespace() && char != ';' -> throw IllegalArgumentException("A query is one statement")
                char == ';' -> (if (end < 0) index.also { end = it } else index) + 1
                char in QUOTES -> closing(sql, index, QUOTES.getValue(char))
                else -> index + 1
            }
    }
    val statement = if (end < 0) sql else sql.substring(0, end)
    val first =
        statement
            .withoutComments()
            .trimStart()
            .takeWhile { it.isLetter() }
            .uppercase()
    require(first == "SELECT" || first == "WITH") { "A query is one SELECT" }
    return statement
}

private val QUOTES = mapOf('\'' to '\'', '"' to '"', '`' to '`', '[' to ']')

// A doubled quote inside a quoted name or string is the quote itself, and the next pass reopens it.
private fun closing(
    sql: String,
    start: Int,
    quote: Char,
): Int = sql.indexOf(quote, start + 1).let { if (it < 0) sql.length else it + 1 }

private fun String.withoutComments(): String {
    var text = this
    while (true) {
        val trimmed = text.trimStart()
        text =
            when {
                trimmed.startsWith("--") -> trimmed.substringAfter('\n', "")
                trimmed.startsWith("/*") -> trimmed.substringAfter("*/", "")
                else -> return trimmed
            }
    }
}

/** The sheet a SQLite file's query makes: its rows, and the rows of the file's own tables each came from. */
internal class DatabaseSheet(
    val columns: List<String>,
    val cells: List<List<String>>,
    val rows: List<Row>,
    val databaseRows: Map<SourceRow, Set<DatabaseRow>>,
)

internal fun Strategy.databaseSheet(
    result: QueryResult,
    fileName: String,
): DatabaseSheet {
    val context = Context(mapOf(FILE to Fact(fileName)))
    val cells = result.rows.map { row -> row.map { it.orEmpty() } }
    val rows = cells.mapIndexed { index, values -> TableRow(result.columns, values, SourceRow(SQLITE_SHEET, index), context) }
    val compiled = Compiled()
    val databaseRows =
        rows
            .associate { row ->
                val evaluation = Evaluation(row, emptyMap(), compiled)
                val from =
                    rowsFrom.flatMap { [table, keys] ->
                        keys.mapNotNull { key ->
                            val values = key.mapValues { [_, value] -> evaluation.text(value)?.value }
                            // A row an outer join found nothing for has no key, and came from no row of that table.
                            if (values.values.any { it == null }) {
                                null
                            } else {
                                DatabaseRow(table, Json.encodeToString(values.mapValues { [_, value] -> checkNotNull(value) }))
                            }
                        }
                    }
                row.rows.single() to from.toSet()
            }.filterValues { it.isNotEmpty() }
    return DatabaseSheet(result.columns, cells, rows, databaseRows)
}

/** A SQLite file's query makes one sheet. */
internal const val SQLITE_SHEET = 0
