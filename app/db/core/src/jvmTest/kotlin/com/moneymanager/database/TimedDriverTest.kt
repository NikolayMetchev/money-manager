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
    fun `blocking statements log their outcome and bindings`() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
            val logs = SqlLog()
            val driver = TimedDriver(jdbc, logs.logger)
            assertEquals(0L, driver.execute(null, "CREATE TABLE sample (value TEXT NOT NULL)", 0).value)
            assertEquals(1L, driver.execute(null, "INSERT INTO sample VALUES (?)", 1) { bindString(0, "bound value") }.value)
            assertFailsWith<SQLException> { driver.execute(null, "INSERT INTO missing VALUES (1)", 0) }

            assertEquals(3, logs.messages.size)
            assertTrue(logs.messages[1].startsWith("execute ok in "))
            assertTrue(logs.messages[1].endsWith(""" | INSERT INTO sample VALUES (?) | bindings [1="bound value"]"""))
            assertTrue(logs.messages[2].startsWith("execute failed in "))
        }
    }

    @Test
    fun `queries log bindings in parameter order on one line`() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
            val logs = SqlLog()
            val driver = TimedDriver(jdbc, logs.logger)
            val result =
                driver.executeQuery(null, "SELECT ?, ?, ?, ?, ?, ?", { cursor ->
                    check(cursor.next().value)
                    QueryResult.Value(cursor.getString(0))
                }, 6) {
                    bindLong(1, 7)
                    bindString(0, "a\nb")
                    bindDouble(2, 1.5)
                    bindBoolean(3, true)
                    bindString(4, null)
                    bindBytes(5, byteArrayOf(1, 2))
                }

            assertEquals("a\nb", result.value)
            assertTrue(
                logs.messages.single().endsWith(
                    """ | SELECT ?, ?, ?, ?, ?, ? | bindings [1="a\nb", 2=7, 3=1.5, 4=true, 5=null, 6=<blob 2 bytes>]""",
                ),
            )
        }
    }

    @Test
    fun `deferred results are logged only after await`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { jdbc ->
                val logs = SqlLog()
                val delegate = DeferredDriver(jdbc)
                val driver = TimedDriver(delegate, logs.logger)
                jdbc.execute(null, "CREATE TABLE sample (value TEXT NOT NULL)", 0)
                val result = driver.execute(null, "INSERT INTO sample VALUES (?)", 1) { bindString(0, "bound value") }

                assertTrue(logs.messages.isEmpty())
                assertEquals(1L, result.await())
                val message = logs.messages.single()
                assertTrue(message.startsWith("execute ok in "))
                assertTrue(message.endsWith(""" | INSERT INTO sample VALUES (?) | bindings [1="bound value"]"""))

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
    private val delegate: SqlDriver,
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
            delegate.execute(identifier, sql, parameters, binders).await()
        }
}
