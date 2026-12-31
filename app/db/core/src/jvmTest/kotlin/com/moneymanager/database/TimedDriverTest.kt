package com.moneymanager.database

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import co.touchlab.kermit.StaticConfig
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TimedDriverTest {
    @Test
    fun `blocking statements log their outcome and keep bound values private`() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
            val logs = SqlLog()
            val driver = TimedDriver(jdbc, logs.logger)
            assertEquals(0L, driver.execute(null, "CREATE TABLE sample (value TEXT NOT NULL)", 0).value)
            assertEquals(1L, driver.execute(null, "INSERT INTO sample VALUES (?)", 1) { bindString(0, "private value") }.value)
            assertFailsWith<SQLException> { driver.execute(null, "INSERT INTO missing VALUES (1)", 0) }

            assertEquals(3, logs.messages.size)
            assertTrue(logs.messages[1].startsWith("execute ok in "))
            assertTrue(logs.messages[1].endsWith(" | INSERT INTO sample VALUES (?)"))
            assertTrue(logs.messages[2].startsWith("execute failed in "))
        }
    }

    @Test
    fun `deferred results are logged only after await`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
                val logs = SqlLog()
                val delegate = DeferredDriver(jdbc)
                val driver = TimedDriver(delegate, logs.logger)
                val result = driver.execute(null, "INSERT INTO asset VALUES (?)", 1) { bindString(0, "private value") }

                assertTrue(logs.messages.isEmpty())
                assertEquals(1L, result.await())
                val message = logs.messages.single()
                assertTrue(message.startsWith("execute ok in "))
                assertTrue(message.endsWith(" | INSERT INTO asset VALUES (?)"))

                val failed = driver.execute(null, "FAIL", 0)
                assertEquals(1, logs.messages.size)
                assertSame(delegate.failure, assertFailsWith<IllegalStateException> { failed.await() })
                assertTrue(logs.messages.last().startsWith("execute failed in "))

                assertNull(driver.dispatch<String?> { null })
                assertEquals(1, delegate.dispatches)
                assertSame(driver, driver.withQueryTiming())
            }
        }
}

private class SqlLog : LogWriter() {
    val messages = mutableListOf<String>()
    val logger = Logger(StaticConfig(Severity.Info, listOf(this)), "LedgerSql")

    override fun log(
        severity: Severity,
        message: String,
        tag: String,
        throwable: Throwable?,
    ) {
        messages += message
    }
}

private class DeferredDriver(
    delegate: SqlDriver,
) : SqlDriver by delegate,
    SuspendingTransacter.TransactionDispatcher {
    val failure = IllegalStateException("Statement failed")
    var dispatches = 0
        private set

    override suspend fun <R> dispatch(transaction: suspend () -> R): R {
        dispatches++
        return transaction()
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> =
        QueryResult.AsyncValue {
            yield()
            if (sql == "FAIL") throw failure
            1L
        }
}
