package com.moneymanager.test.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import kotlin.time.Instant

/** The device that tests change a database on, unless they are about devices. */
val TEST_DEVICE = Device("test-device-0000-0000-0000-000000000000", "Test computer")

/** A change made on the test device at this time. */
fun Instant.onTestDevice(): ChangeStamp = ChangeStamp(this, TEST_DEVICE)

/**
 * Starts a change without the engine, for tests that write to the tables themselves. In a transaction, as a driver may
 * read on another connection, which knows nothing of the insert.
 */
suspend fun LedgerDatabase.insertTestChange(at: String): Long =
    transactionWithResult {
        write.importFoldersQueries.registerDevice(TEST_DEVICE.installation, TEST_DEVICE.name)
        val device =
            read.importFoldersQueries
                .deviceByInstallation(TEST_DEVICE.installation)
                .awaitAsOne()
                .id
        write.ledgerQueries.insertChange(at, device)
        read.ledgerQueries
            .lastId()
            .awaitAsOne()
    }

/** Removes the sole conclusion and records the rules that left it out. */
suspend fun LedgerDatabase.simulateOlderConclusion(
    at: Instant,
    rules: Int,
) {
    val transaction =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .single()
            .transaction_id
    write.ledgerQueries.deleteTransaction(transaction)
    write.decisionsQueries.saveChangeRules(insertTestChange(at.toString()), rules.toLong())
}
