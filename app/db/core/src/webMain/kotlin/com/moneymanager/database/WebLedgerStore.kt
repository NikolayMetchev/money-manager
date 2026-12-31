@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.database

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.use
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.sqlite3.driver.SqliteChannel
import com.moneymanager.sqlite3.driver.SqliteException
import com.moneymanager.sqlite3.driver.WebSqliteDriver
import com.moneymanager.sqlite3.driver.sqliteRequest
import kotlinx.coroutines.CoroutineDispatcher
import org.khronos.webgl.toByteArray
import org.khronos.webgl.toInt8Array
import kotlin.js.ExperimentalWasmJsInterop

/** Databases in the browser's SQLite worker, by name.  `onCreate` fills a new one. */
class WebLedgerStore(
    private val channel: SqliteChannel,
    private val dispatcher: CoroutineDispatcher = ioDispatcher,
    private val onCreate: suspend (LedgerDatabase) -> Unit = {},
) : LedgerStore {
    override suspend fun exists(location: String): Boolean = channel.send(sqliteRequest("exists", location)).exists == true

    override suspend fun open(location: String): Ledger =
        openLedger(
            store = this,
            location = location,
            format = if (exists(location)) detectLedgerFormat(location) else null,
            connect = { connect(location) },
            delete = {
                val _ = channel.send(sqliteRequest("delete", location))
            },
            onCreate = onCreate,
            dispatcher = dispatcher,
            // Takes a turn as a write does: the worker has one connection, so a snapshot taken during a transaction
            // would hold what may yet be rolled back.
            image = { driver ->
                driver.dispatch {
                    checkNotNull(channel.send(sqliteRequest("snapshot", location)).bytes).toByteArray()
                }
            },
        )

    override suspend fun replace(
        location: String,
        image: ByteArray,
    ) {
        if (formatOf(image) != LedgerFormat.V2) throw LedgerOpenException(NOT_AN_IMAGE)
        val _ = channel.send(sqliteRequest("replace", location) { bytes = image.toInt8Array() })
    }

    override suspend fun delete(location: String) {
        val _ = channel.send(sqliteRequest("delete", location))
    }

    // Looked at in memory, as the store has no spare place to put a file while it is checked.
    private suspend fun formatOf(image: ByteArray): LedgerFormat =
        try {
            timeSql("query", TABLE_NAMES) {
                val rows =
                    checkNotNull(
                        channel
                            .send(
                                sqliteRequest("inspect", null) {
                                    bytes = image.toInt8Array()
                                    sql = TABLE_NAMES
                                },
                            ).rows,
                    )
                ledgerFormat((0 until rows.length).mapNotNullTo(mutableSetOf()) { checkNotNull(rows[it])[0]?.toString() })
            }
        } catch (_: SqliteException) {
            LedgerFormat.UNKNOWN
        }

    override suspend fun stored(): List<String> {
        val names = checkNotNull(channel.send(sqliteRequest("list", null)).names)
        // A copy that a closed tab left behind isn't one of the person's databases.
        return (0 until names.length).mapNotNull { names[it]?.toString() }.filterNot { COPY_MARKER in it }
    }

    private suspend fun connect(name: String): TimedDriver {
        val _ = channel.send(sqliteRequest("open", name))
        val driver = WebSqliteDriver(channel, name).withQueryTiming()
        driver.execute(null, "PRAGMA foreign_keys = ON", 0).await()
        return driver
    }

    // Reads only, so a database of another kind stays as it is.
    private suspend fun detectLedgerFormat(name: String): LedgerFormat =
        try {
            val _ = channel.send(sqliteRequest("open", name))
            WebSqliteDriver(channel, name).withQueryTiming().use { driver ->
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
