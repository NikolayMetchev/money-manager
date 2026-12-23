@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.core.strategy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import org.khronos.webgl.toInt8Array
import kotlin.js.ExperimentalWasmJsInterop

actual fun platformSqliteFiles(): SqliteFiles? = WebSqliteFiles

private object WebSqliteFiles : SqliteFiles {
    @Suppress("TooGenericExceptionCaught") // JS and Wasm expose SQLite errors as different Throwable types.
    override suspend fun <T> open(
        bytes: ByteArray,
        read: suspend (SqliteFile) -> T,
    ): T {
        val snapshot =
            try {
                openSnapshot(sqliteSnapshot(bytes).toInt8Array(), ::decimalRatio).await()
            } catch (failure: Throwable) {
                if (failure is CancellationException) throw failure
                throw IllegalArgumentException(failure.message ?: "Could not open the SQLite snapshot", failure)
            }
        try {
            return read(WebSqliteFile(snapshot))
        } finally {
            snapshot.close()
        }
    }
}

private class WebSqliteFile(
    private val snapshot: Snapshot,
) : SqliteFile {
    @Suppress("REDUNDANT_CALL_OF_CONVERSION_METHOD", "TooGenericExceptionCaught") // JS and Wasm interop differs.
    override suspend fun query(sql: String): QueryResult =
        try {
            val result = snapshot.query(oneSelect(sql))
            QueryResult(
                (0 until result.columns.length).map { result.columns[it].toString() },
                (0 until result.rows.length).map { index ->
                    val row = checkNotNull(result.rows[index])
                    (0 until row.length).map { row[it]?.toString() }
                },
            )
        } catch (failure: Throwable) {
            throw IllegalArgumentException(failure.message ?: "SQLite refused the query", failure)
        }
}
