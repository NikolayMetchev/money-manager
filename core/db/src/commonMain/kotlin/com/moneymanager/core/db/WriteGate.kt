package com.moneymanager.core.db

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class LedgerLockedException(
    message: String,
) : IllegalStateException(message)

/**
 * Stands between the queries and the database, so that no write gets round a lock. Every write is a statement that is
 * executed, and every read one that is queried: no statement of the schema writes by returning rows.
 */
internal class WriteGate(
    real: SqlDriver,
) {
    private val lock = MutableStateFlow<String?>(null)

    val locks: StateFlow<String?> = lock.asStateFlow()

    var locked: String?
        get() = lock.value
        set(value) {
            lock.value = value
        }

    val driver: SqlDriver =
        // The browser's driver also hands out turns to transactions, which SQLDelight asks the driver it was given for.
        if (real is SuspendingTransacter.TransactionDispatcher) Dispatching(real, real) else Gated(real)

    private open inner class Gated(
        private val real: SqlDriver,
    ) : SqlDriver by real {
        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<Long> {
            locked?.let { throw LedgerLockedException(it) }
            return real.execute(identifier, sql, parameters, binders)
        }
    }

    private inner class Dispatching(
        real: SqlDriver,
        dispatcher: SuspendingTransacter.TransactionDispatcher,
    ) : Gated(real),
        SuspendingTransacter.TransactionDispatcher by dispatcher
}
