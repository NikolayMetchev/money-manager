package com.moneymanager.core.db

import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** An open database, which stays open until [close]. */
class Ledger(
    val location: String,
    val database: MoneyManagerDatabase,
    private val driver: SqlDriver,
) : AutoCloseable {
    override fun close() = driver.close()
}

/**
 * Where a platform keeps its databases, and how one is opened. A location is what the platform names a database by: a
 * path on a computer and on Android, a name in the browser.
 */
interface LedgerStore {
    /** [location] in the form that is remembered, which names the same database wherever it is read from. */
    fun canonical(location: String): String = location

    suspend fun exists(location: String): Boolean

    /**
     * Opens the database at [location], or creates it if there is none. Whether it is there decides which, never what is
     * in it. Throws [LedgerOpenException] on anything else that is there, and leaves that as it was.
     */
    suspend fun open(location: String): Ledger

    /** The databases that can be listed, for a platform without a file dialog. */
    suspend fun stored(): List<String> = emptyList()
}
