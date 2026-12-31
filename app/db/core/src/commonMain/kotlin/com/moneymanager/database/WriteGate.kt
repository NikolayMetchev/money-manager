package com.moneymanager.database

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.moneymanager.database.sql.write.ledger.LedgerQueries
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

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
 *
 * It also takes every statement off the caller's thread, which may be the one that draws the screen: a suspend function
 * alone doesn't, as the drivers block whichever thread calls them.
 */
internal class WriteGate(
    driver: SqlDriver,
    private val dispatcher: CoroutineDispatcher,
) {
    private val real = driver.withQueryTiming()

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

    private val written = MutableStateFlow(0L)

    /** How many write statements have run, by which a copy knows that it is out of date. */
    val writes: Long get() = written.value

    /** While set, is told of every statement that writes. */
    var journal: ((Write) -> Unit)? = null

    private val markKey = object : CoroutineContext.Key<Mark> {}

    suspend fun hasUncommittedWrites(): Boolean = currentCoroutineContext()[markKey]?.renewed == true

    val driver: SqlDriver = Gated { locked }
    val rulesDriver: SqlDriver = Gated { externalLock }

    suspend fun compact() {
        locked?.let { throw LedgerLockedException(it) }
        // VACUUM cannot run in a transaction and only changes the file's layout.
        withContext(dispatcher) { compactLedger(real) }
        written.update { it + 1 }
    }

    private inner class Gated(
        private val lock: () -> String?,
    ) : SqlDriver by real,
        SuspendingTransacter.TransactionDispatcher {
        private val marks = LedgerQueries(real)

        override suspend fun <R> dispatch(transaction: suspend () -> R): R {
            if (currentCoroutineContext()[markKey] != null) return transaction()

            // Change threads only here, before the transaction begins: the drivers keep an open one per thread.
            return withContext(dispatcher) {
                val run = suspend { withContext(Mark(markKey)) { transaction() } }
                real.dispatch(run)
            }
        }

        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> =
            QueryResult.AsyncValue {
                val query = suspend { real.executeQuery(identifier, sql, mapper, parameters, binders).await() }
                // Inside a transaction this is its thread already, and it must stay there.
                if (currentCoroutineContext()[markKey] != null) query() else withContext(dispatcher) { query() }
            }

        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<Long> =
            QueryResult.AsyncValue {
                // The browser owns one connection, so inspect its transaction only after taking our turn.
                dispatch {
                    lock()?.let { throw LedgerLockedException(it) }
                    val mark = checkNotNull(currentCoroutineContext()[markKey])
                    if (real.currentTransaction() == null) {
                        marks.transactionWithResult { executeAndMark(identifier, sql, parameters, binders, mark) }
                    } else {
                        executeAndMark(identifier, sql, parameters, binders, mark)
                    }
                }
            }

        private suspend fun executeAndMark(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
            mark: Mark,
        ): Long =
            real.execute(identifier, sql, parameters, binders).await().also { changed ->
                written.update { it + 1 }
                journal?.invoke(Write(identifier, sql, parameters, binders, changed))
                if (changed > 0 && !mark.renewed) {
                    // Keep the mark with the write on rollback, and let SQLDelight notify listeners on commit.
                    marks.renewMark()
                    mark.renewed = true
                }
            }
    }

    private class Mark(
        key: CoroutineContext.Key<Mark>,
    ) : AbstractCoroutineContextElement(key) {
        var renewed = false
    }
}
