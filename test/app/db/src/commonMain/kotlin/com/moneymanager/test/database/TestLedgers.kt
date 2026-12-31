package com.moneymanager.test.database

import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LedgerStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** The platform's own store, and a place in it for a database that no test has used. */
class TestLedgers(
    val store: LedgerStore,
    val location: String,
    private val remove: suspend () -> Unit,
) {
    suspend fun delete(): Unit = remove()
}

/** Runs [block] on a new database of the platform's own store, for what a database in memory can't do, such as a copy of it. */
suspend fun <T> withTestLedger(block: suspend (Ledger) -> T): T {
    val ledgers = testLedgers()
    return try {
        ledgers.store.open(ledgers.location).use { block(it) }
    } finally {
        ledgers.delete()
    }
}

/** Puts a database that isn't v2's at the location: version 1's when [versionOne], else some other program's. */
expect suspend fun TestLedgers.writeOtherDatabase(versionOne: Boolean)

/** The bytes at the location, to tell that nothing was changed. */
expect suspend fun TestLedgers.readBytes(): ByteArray

/** Its databases read and save on the thread that asks, unless [dispatcher] says otherwise. */
expect fun testLedgers(
    dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    onCreate: suspend (LedgerDatabase) -> Unit = {},
): TestLedgers

internal fun otherTables(versionOne: Boolean): List<String> =
    (if (versionOne) listOf("account", "transfer") else listOf("something"))
        .map { "CREATE TABLE $it (id INTEGER PRIMARY KEY)" }
