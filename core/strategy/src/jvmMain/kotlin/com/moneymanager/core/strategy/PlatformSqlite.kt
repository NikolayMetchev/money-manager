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
        val snapshot = sqliteSnapshot(bytes)
        val connection = DriverManager.getConnection("jdbc:sqlite::memory:").unwrap(SQLiteConnection::class.java)
        return connection.use {
            it.deserialize("main", snapshot)
            Function.create(it, "decimal_ratio", DecimalRatio())
            it.createStatement().use { statement ->
                statement.execute("PRAGMA trusted_schema = 0")
                statement.execute("PRAGMA query_only = 1")
            }
            read(JdbcSqliteFile(it))
        }
    }
}

private class JdbcSqliteFile(
    private val connection: SQLiteConnection,
) : SqliteFile {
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
private class DecimalRatio : Function() {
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
