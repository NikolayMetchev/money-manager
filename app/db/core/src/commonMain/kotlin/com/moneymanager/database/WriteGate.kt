package com.moneymanager.database

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One statement that wrote, as it can be run again, and how many rows it changed. */
internal class Write(
    val identifier: Int?,
    val sql: String,
    val parameters: Int,
    val binders: (SqlPreparedStatement.() -> Unit)?,
    val changed: Long,
)

/** A write that a lock refused. It is a refusal like any other, so a page says why instead of failing. */
class LedgerLockedException(
    message: String,
) : IllegalArgumentException(message)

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

    /** How many statements have written, by which a copy knows that it is out of date. */
    var writes = 0L
        private set

    /** While set, is told of every statement that writes. */
    var journal: ((Write) -> Unit)? = null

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
            val result = real.execute(identifier, sql, parameters, binders)
            val kept = journal
            if (kept == null) {
                writes++
                return result
            }
            return QueryResult.AsyncValue {
                result.await().also {
                    writes++
                    kept(Write(identifier, sql, parameters, binders, it))
                }
            }
        }
    }

    private inner class Dispatching(
        real: SqlDriver,
        dispatcher: SuspendingTransacter.TransactionDispatcher,
    ) : Gated(real),
        SuspendingTransacter.TransactionDispatcher by dispatcher
}
