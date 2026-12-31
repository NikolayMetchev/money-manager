package com.moneymanager.database

import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import kotlinx.coroutines.CoroutineDispatcher

internal enum class LedgerFormat { V2, LEGACY, UNKNOWN }

internal fun ledgerFormat(tables: Set<String>): LedgerFormat =
    when {
        "database_mark" in tables && "ledger_transaction" in tables -> LedgerFormat.V2
        "account" in tables && "transfer" in tables -> LedgerFormat.LEGACY
        else -> LedgerFormat.UNKNOWN
    }

private const val VERSION_1 =
    "This is a Money Manager 1 database, which can't be converted. Make a new one and add your files again. " +
        "Money Manager 1 still opens this one."

internal const val TABLE_NAMES = "SELECT name FROM sqlite_master WHERE type = 'table'"

internal const val BUSY_TIMEOUT_MILLIS = 5_000

/**
 * What every platform does to open a database. [format] is what is at [location], or null when nothing is; finding it
 * out must not change it. [onCreate] fills a new database. A creation that fails is undone by [delete]: what it left would
 * be taken for a database at the next start. The statements of the database run on [dispatcher].
 */
internal suspend fun openLedger(
    store: LedgerStore,
    location: String,
    format: LedgerFormat?,
    connect: suspend () -> SqlDriver,
    delete: suspend () -> Unit,
    onCreate: suspend (LedgerDatabase) -> Unit,
    image: suspend (TimedDriver) -> ByteArray,
    dispatcher: CoroutineDispatcher,
): Ledger {
    when (format) {
        LedgerFormat.LEGACY -> throw LedgerOpenException(VERSION_1)
        LedgerFormat.UNKNOWN -> throw LedgerOpenException("This file is not a Money Manager database.")
        LedgerFormat.V2, null -> Unit
    }
    val exists = format != null
    var driver: SqlDriver? = null
    var opened = false
    try {
        val connected = connect().withQueryTiming().also { driver = it }
        val database = LedgerDatabase(connected, dispatcher)
        if (!exists) {
            // One transaction for the whole creation. On its own each of the schema's few hundred statements would wait for the
            // disk, which took over ten seconds on Windows.
            database.transaction {
                MoneyManagerDatabase.Schema.create(connected).await()
                onCreate(database)
            }
        }
        opened = true
        return Ledger(location, connected, store, dispatcher) { image(connected) }
    } finally {
        if (!opened) {
            driver?.close()
            if (!exists) delete()
        }
    }
}

internal const val NOT_AN_IMAGE = "This is not a Money Manager 2 database."
