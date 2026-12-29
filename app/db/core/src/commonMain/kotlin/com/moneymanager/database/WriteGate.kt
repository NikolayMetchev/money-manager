package com.moneymanager.database

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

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
    private data class Locks(
        val external: String? = null,
        val rules: String? = null,
    ) {
        val reason: String? get() = external ?: rules
    }

    private val state = MutableStateFlow(Locks())

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    val locks: StateFlow<String?> =
        object : StateFlow<String?> {
            override val value: String? get() = state.value.reason
            override val replayCache: List<String?> get() = listOf(value)

            override suspend fun collect(collector: FlowCollector<String?>): Nothing {
                state.map { it.reason }.distinctUntilChanged().collect(collector)
                error("The write locks flow completed")
            }
        }

    val externalLocks = state.map { it.external }.distinctUntilChanged()
    val locked: String? get() = state.value.reason
    var externalLock: String?
        get() = state.value.external
        set(value) {
            state.update { it.copy(external = value) }
        }

    fun lockForRules(reason: String?) {
        state.update { it.copy(rules = reason) }
    }

    /** How many statements have written, by which a copy knows that it is out of date. */
    var writes = 0L
        private set

    /** While set, is told of every statement that writes. */
    var journal: ((Write) -> Unit)? = null

    val driver: SqlDriver = gated(real) { locked }
    val rulesDriver: SqlDriver = gated(real) { externalLock }

    private fun gated(
        real: SqlDriver,
        lock: () -> String?,
    ): SqlDriver =
        // The browser's driver also hands out turns to transactions.
        if (real is SuspendingTransacter.TransactionDispatcher) Dispatching(real, real, lock) else Gated(real, lock)

    private open inner class Gated(
        private val real: SqlDriver,
        private val lock: () -> String?,
    ) : SqlDriver by real {
        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<Long> {
            lock()?.let { throw LedgerLockedException(it) }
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
        lock: () -> String?,
    ) : Gated(real, lock),
        SuspendingTransacter.TransactionDispatcher by dispatcher
}
