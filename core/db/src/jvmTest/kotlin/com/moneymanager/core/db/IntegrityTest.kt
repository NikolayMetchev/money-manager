package com.moneymanager.core.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IntegrityTest {
    @Test
    fun `the assembled schema has no invalid foreign keys or logical violations when empty`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val hasViolation =
                    driver
                        .executeQuery(null, "PRAGMA foreign_key_check", { cursor ->
                            QueryResult.Value(cursor.next().value)
                        }, 0)
                        .value
                assertFalse(hasViolation)
                assertTrue(MoneyManagerDatabase(driver).integrityProblems().isEmpty())
            }
        }
}
