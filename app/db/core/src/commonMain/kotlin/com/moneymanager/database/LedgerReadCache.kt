package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import kotlinx.atomicfu.locks.reentrantLock

/** A key for a read result shared by the callers of one open ledger. */
class LedgerReadKey<T : Any>

internal class LedgerReadCache(
    private val database: LedgerDatabase,
    private val gate: WriteGate,
) {
    private class Entry<T : Any>(
        val mark: String,
        val value: T,
    )

    private val lock = reentrantLock()
    private val entries = mutableMapOf<LedgerReadKey<*>, Entry<*>>()

    suspend fun <T : Any> get(
        key: LedgerReadKey<T>,
        load: suspend (T?) -> T,
    ): T =
        database.transactionWithResult {
            // An outer write may still change rows under the same mark or roll back.
            if (gate.hasUncommittedWrites()) {
                load(null)
            } else {
                // Desktop, Android and Native SQL calls complete on the transaction thread. The browser
                // serializes transactions in its driver, including while its worker is answering a query.
                lock.lock()
                try {
                    val mark =
                        database.read.ledgerQueries
                            .mark()
                            .awaitAsOne()

                    @Suppress("UNCHECKED_CAST")
                    val entry = entries[key] as Entry<T>?
                    if (entry?.mark == mark) {
                        entry.value
                    } else {
                        load(entry?.value).also { entries[key] = Entry(mark, it) }
                    }
                } finally {
                    lock.unlock()
                }
            }
        }
}
