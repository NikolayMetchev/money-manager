package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CallerThreadTest {
    @Test
    fun noStatementRunsOnTheCallersThread() =
        runTest {
            onAWatchedLedger { database, threads ->
                database.read.ledgerQueries
                    .mark()
                    .awaitAsOne()

                assertTrue(threads.isNotEmpty())
                assertFalse(CALLER in threads, "A query ran on the caller's thread")
            }
        }

    @Test
    fun aTransactionStaysOnOneThreadThatIsNotTheCallers() =
        runTest {
            onAWatchedLedger { database, threads ->
                database.transaction {
                    repeat(3) {
                        database.read.ledgerQueries
                            .mark()
                            .awaitAsOne()
                    }
                }

                assertEquals(1, threads.toSet().size)
                assertFalse(CALLER in threads, "A transaction ran on the caller's thread")
            }
        }

    /** Calls [block] from a thread of its own, standing for the one that draws the screen. */
    private suspend fun onAWatchedLedger(block: suspend (LedgerDatabase, List<String>) -> Unit) {
        LedgerDriver(JdbcSqliteDriver.IN_MEMORY, ledgerProperties()).use { driver ->
            MoneyManagerDatabase.Schema.create(driver).await()
            val watched = WatchedDriver(driver)
            Executors.newSingleThreadExecutor { Thread(it, CALLER) }.asCoroutineDispatcher().use { caller ->
                withContext(caller) { block(LedgerDatabase(watched), watched.threads) }
            }
        }
    }

    private class WatchedDriver(
        private val real: SqlDriver,
    ) : SqlDriver by real {
        val threads = mutableListOf<String>()

        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            // Without the suffix that coroutine debugging adds to a thread's name.
            threads += Thread.currentThread().name.substringBefore(" @")
            return real.executeQuery(identifier, sql, mapper, parameters, binders)
        }
    }

    private companion object {
        const val CALLER = "caller"
    }
}
