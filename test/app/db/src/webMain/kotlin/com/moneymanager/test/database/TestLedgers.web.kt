@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.test.database

import app.cash.sqldelight.db.use
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.WebLedgerStore
import com.moneymanager.sqlite3.driver.WebSqliteDriver
import com.moneymanager.sqlite3.driver.sqliteRequest
import com.moneymanager.test.sqlite3.MemorySqliteChannel
import kotlinx.coroutines.CoroutineDispatcher
import org.khronos.webgl.toByteArray
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.random.Random

actual fun testLedgers(
    dispatcher: CoroutineDispatcher,
    onCreate: suspend (LedgerDatabase) -> Unit,
): TestLedgers {
    val name = "/mm-ledger-${Random.nextLong().toULong()}.db"
    return TestLedgers(WebLedgerStore(MemorySqliteChannel, dispatcher, onCreate), name) {
        val _ = MemorySqliteChannel.send(sqliteRequest("delete", name))
    }
}

actual suspend fun TestLedgers.writeOtherDatabase(versionOne: Boolean) {
    val _ = MemorySqliteChannel.send(sqliteRequest("open", location))
    WebSqliteDriver(MemorySqliteChannel, location).use { driver ->
        otherTables(versionOne).forEach { driver.execute(null, it, 0).await() }
    }
}

actual suspend fun TestLedgers.readBytes(): ByteArray =
    checkNotNull(MemorySqliteChannel.send(sqliteRequest("read", location)).bytes).toByteArray()
