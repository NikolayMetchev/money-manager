@file:OptIn(ExperimentalForeignApi::class)

package com.moneymanager.core.strategy

import com.moneymanager.sqlite3.mm_sqlite_column_text
import com.moneymanager.sqlite3.mm_sqlite_ratio_function
import com.moneymanager.sqlite3.mm_sqlite_result_text
import com.moneymanager.sqlite3.mm_sqlite_value_text
import com.moneymanager.sqlite3.openSqliteSnapshot
import com.moneymanager.sqlite3.sqlite3_close
import com.moneymanager.sqlite3.sqlite3_column_count
import com.moneymanager.sqlite3.sqlite3_column_name
import com.moneymanager.sqlite3.sqlite3_errmsg
import com.moneymanager.sqlite3.sqlite3_finalize
import com.moneymanager.sqlite3.sqlite3_prepare_v2
import com.moneymanager.sqlite3.sqlite3_result_error
import com.moneymanager.sqlite3.sqlite3_result_null
import com.moneymanager.sqlite3.sqlite3_step
import com.moneymanager.sqlite3.sqlite3_stmt_readonly
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value

actual fun platformSqliteFiles(): SqliteFiles? = NativeSqliteFiles

private const val OK = 0
private const val ROW = 100
private const val DONE = 101

private object NativeSqliteFiles : SqliteFiles {
    override suspend fun <T> open(
        bytes: ByteArray,
        read: suspend (SqliteFile) -> T,
    ): T {
        val snapshot = sqliteSnapshot(bytes)
        val database =
            openSqliteSnapshot(snapshot)
                ?: throw IllegalArgumentException("Could not open the SQLite snapshot")
        try {
            require(mm_sqlite_ratio_function(database, staticCFunction(::ratio)) == OK) { error(database) }
            return read(NativeSqliteFile(database))
        } finally {
            sqlite3_close(database)
        }
    }
}

private class NativeSqliteFile(
    private val database: COpaquePointer,
) : SqliteFile {
    override suspend fun query(sql: String): QueryResult =
        memScoped {
            val prepared = alloc<COpaquePointerVar>()
            require(sqlite3_prepare_v2(database, oneSelect(sql), -1, prepared.ptr, null) == OK) { error(database) }
            val statement = requireNotNull(prepared.value) { "A query is one SELECT" }
            try {
                require(sqlite3_stmt_readonly(statement) != 0) { "A query is one SELECT" }
                val columns = (0 until sqlite3_column_count(statement)).map { checkNotNull(sqlite3_column_name(statement, it)).toKString() }
                val rows =
                    buildList {
                        var result = sqlite3_step(statement)
                        while (result == ROW) {
                            add(columns.indices.map { mm_sqlite_column_text(statement, it)?.toKString() })
                            result = sqlite3_step(statement)
                        }
                        require(result == DONE) { error(database) }
                    }
                QueryResult(columns, rows)
            } finally {
                sqlite3_finalize(statement)
            }
        }
}

private fun error(database: COpaquePointer): String = sqlite3_errmsg(database)?.toKString() ?: "SQLite refused the query"

@Suppress("UnusedParameter", "TooGenericExceptionCaught") // A Kotlin exception must never escape the SQLite callback.
private fun ratio(context: COpaquePointer?, count: Int, arguments: CPointer<COpaquePointerVar>?) {
    try {
        val numerator = mm_sqlite_value_text(arguments?.get(0))?.toKString()
        val denominator = mm_sqlite_value_text(arguments?.get(1))?.toKString()
        val result = decimalRatio(numerator, denominator)
        if (result == null) sqlite3_result_null(context) else mm_sqlite_result_text(context, result)
    } catch (failure: Exception) {
        sqlite3_result_error(context, failure.message ?: "Could not divide", -1)
    }
}
