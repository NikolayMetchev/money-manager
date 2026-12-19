package com.moneymanager.core.strategy

import org.sqlite.Function
import org.sqlite.SQLiteConnection
import org.sqlite.SQLiteErrorCode
import org.sqlite.SQLiteException
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.DriverManager
import java.sql.SQLException

actual fun platformSqliteFiles(): SqliteFiles? = JdbcSqliteFiles

/** sqlite-jdbc, over an in-memory copy of the bytes. */
internal object JdbcSqliteFiles : SqliteFiles {
    override suspend fun <T> open(
        bytes: ByteArray,
        read: suspend (SqliteFile) -> T,
    ): T {
        require(bytes.size >= HEADER.size && bytes.copyOf(HEADER.size).contentEquals(HEADER)) { "This isn't a SQLite database" }
        val connection = DriverManager.getConnection("jdbc:sqlite::memory:").unwrap(SQLiteConnection::class.java)
        return connection.use {
            it.deserialize(DB_MAIN, legacyJournal(bytes))
            Function.create(it, "decimal_ratio", DecimalRatio)
            it.createStatement().use { statement -> statement.execute("PRAGMA query_only = 1") }
            read(JdbcSqliteFile(it))
        }
    }

    // A database written in WAL mode says so in its header, and an in-memory copy of it then can't be opened. The bytes
    // are what was checkpointed, so they read the same as a rollback-journal database.
    private fun legacyJournal(bytes: ByteArray): ByteArray =
        if (bytes[WRITE_VERSION] == WAL || bytes[READ_VERSION] == WAL) {
            bytes.copyOf().also {
                it[WRITE_VERSION] = LEGACY
                it[READ_VERSION] = LEGACY
            }
        } else {
            bytes
        }

    private val HEADER = "SQLite format 3\u0000".encodeToByteArray()
    private const val DB_MAIN = "main"
    private const val WRITE_VERSION = 18
    private const val READ_VERSION = 19
    private const val WAL: Byte = 2
    private const val LEGACY: Byte = 1
}

private class JdbcSqliteFile(
    private val connection: SQLiteConnection,
) : SqliteFile {
    override suspend fun tables(): List<String> =
        query("SELECT name FROM sqlite_schema WHERE type = 'table' AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\' ORDER BY name")
            .rows
            .map { checkNotNull(it.single()) }

    override suspend fun query(sql: String): QueryResult {
        val select = oneSelect(sql)
        try {
            connection.prepareStatement(select).use { statement ->
                statement.executeQuery().use { result ->
                    val meta = result.metaData
                    val columns = (1..meta.columnCount).map { meta.getColumnLabel(it) }
                    val rows = buildList { while (result.next()) add(columns.indices.map { result.getString(it + 1) }) }
                    return QueryResult(columns, rows)
                }
            }
        } catch (refusal: SQLException) {
            throw IllegalArgumentException(refusal.message ?: "SQLite refused the query", refusal)
        }
    }
}

private const val RATIO_SCALE = 18

/** `decimal_ratio(numerator, denominator)`: exactly, to 18 places, as GnuCash keeps an amount as two whole numbers. */
private object DecimalRatio : Function() {
    override fun xFunc() {
        if (args() != 2) throw SQLiteException("decimal_ratio takes a numerator and a denominator", SQLiteErrorCode.SQLITE_MISUSE)
        val numerator = value_text(0)
        val denominator = value_text(1)
        if (numerator == null || denominator == null) {
            result()
            return
        }
        result(
            BigDecimal(numerator)
                .divide(BigDecimal(denominator), RATIO_SCALE, RoundingMode.HALF_EVEN)
                .stripTrailingZeros()
                .toPlainString(),
        )
    }
}
