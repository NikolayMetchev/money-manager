@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.test.sqlite3

import com.moneymanager.sqlite3.driver.SqliteChannel
import com.moneymanager.sqlite3.driver.SqliteException
import com.moneymanager.sqlite3.driver.SqliteRequest
import com.moneymanager.sqlite3.driver.SqliteResponse
import com.moneymanager.test.sqlite3.memory.MemoryHandler
import com.moneymanager.test.sqlite3.memory.createMemoryHandler
import kotlinx.coroutines.await
import kotlin.js.ExperimentalWasmJsInterop

/**
 * The browser targets' [SqliteChannel]: the database worker's own handler, run in this process over in-memory
 * databases, so the tests exercise the same protocol the browser does without a worker or OPFS (Node has neither).
 * One handler serves the whole test run, as one worker serves the browser app.
 */
object MemorySqliteChannel : SqliteChannel {
    private var handler: MemoryHandler? = null
    private var nextId = 0

    override suspend fun send(request: SqliteRequest): SqliteResponse {
        val handler = handler ?: createMemoryHandler().await<MemoryHandler>().also { handler = it }
        request.id = nextId++
        val response = handler.handle(request).await<SqliteResponse>()
        response.error?.let { throw SqliteException(it) }
        return response
    }

    // The handler does everything but a restore before its promise first waits, so this has happened on return.
    override fun post(request: SqliteRequest) {
        request.id = nextId++
        checkNotNull(handler) { "Nothing was sent before ${request.type}" }.handle(request)
    }

    override fun close() = Unit
}
