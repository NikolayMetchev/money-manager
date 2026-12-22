@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.core.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.use
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.sqlite3.driver.SqliteChannel
import com.moneymanager.sqlite3.driver.SqliteException
import com.moneymanager.sqlite3.driver.WebSqliteDriver
import com.moneymanager.sqlite3.driver.sqliteRequest
import kotlin.js.ExperimentalWasmJsInterop

/** Databases in the browser's SQLite worker, by name.  `onCreate` fills a new one. */
class WebLedgerStore(
    private val channel: SqliteChannel,
    private val onCreate: suspend (MoneyManagerDatabase) -> Unit = {},
) : LedgerStore {
    override suspend fun exists(location: String): Boolean = channel.send(sqliteRequest("exists", location)).exists == true

    override suspend fun open(location: String): Ledger =
        openLedger(
            location = location,
            exists = exists(location),
            format = { detectLedgerFormat(location) },
            connect = { connect(location) },
            delete = {
                val _ = channel.send(sqliteRequest("delete", location))
            },
            onCreate = onCreate,
        )

    override suspend fun stored(): List<String> {
        val names = checkNotNull(channel.send(sqliteRequest("list", null)).names)
        return (0 until names.length).mapNotNull { names[it]?.toString() }
    }

    private suspend fun connect(name: String): WebSqliteDriver {
        val _ = channel.send(sqliteRequest("open", name))
        val driver = WebSqliteDriver(channel, name)
        driver.execute(null, "PRAGMA foreign_keys = ON", 0).await()
        return driver
    }

    // Reads only, so a database of another kind stays as it is.
    private suspend fun detectLedgerFormat(name: String): LedgerFormat =
        try {
            val _ = channel.send(sqliteRequest("open", name))
            WebSqliteDriver(channel, name).use { driver ->
                val tables =
                    driver
                        .executeQuery(null, TABLE_NAMES, { cursor ->
                            QueryResult.AsyncValue {
                                buildSet {
                                    while (cursor.next().await()) add(checkNotNull(cursor.getString(0)))
                                }
                            }
                        }, 0)
                        .await()
                ledgerFormat(tables)
            }
        } catch (_: SqliteException) {
            LedgerFormat.UNKNOWN
        }
}
