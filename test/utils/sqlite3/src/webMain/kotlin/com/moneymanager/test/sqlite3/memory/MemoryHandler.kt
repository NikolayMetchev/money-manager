@file:JsModule("@moneymanager/sqlite-worker/memory")
@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.test.sqlite3.memory

import com.moneymanager.sqlite3.driver.SqliteRequest
import com.moneymanager.sqlite3.driver.SqliteResponse
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.Promise

/** The database worker's handler over in-memory databases (utils/sqlite3/worker's memory.mjs), in this process. */
external fun createMemoryHandler(): Promise<MemoryHandler>

external interface MemoryHandler : JsAny {
    fun handle(request: SqliteRequest): Promise<SqliteResponse>
}
