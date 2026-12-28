package com.moneymanager.database

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A new kind of decision has to be one that History can tell apart and that can be decided again. */
class DecisionTablesTest {
    @Test
    fun `every table of what a decision says is copied and settles something`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                MoneyManagerDatabase.Schema.create(driver).await()

                fun names(sql: String): List<String> =
                    driver
                        .executeQuery(null, sql, { cursor ->
                            val names = mutableListOf<String>()
                            while (cursor.next().value) names += checkNotNull(cursor.getString(0))
                            QueryResult.Value(names)
                        }, 0)
                        .value

                val trigger = names("SELECT sql FROM sqlite_master WHERE name = 'copy_decision'").single()
                val view = names("SELECT sql FROM sqlite_master WHERE name = 'decision_settles'").single()
                val tables =
                    names(
                        "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'decision\\_%' ESCAPE '\\' ORDER BY name",
                    ) - setOf("decision_again", "decision_carried", "decision_source", "decision_unpaired", "decision_withdrawal")
                assertTrue(tables.size > 30)
                assertEquals(emptyList(), tables.filterNot { "INSERT INTO $it (" in trigger })
                // The record that a decision is about isn't something that it says.
                assertEquals(
                    emptyList(),
                    (tables - "decision_transaction_record").filterNot { Regex("\\b$it\\b") in view },
                )
            }
        }
}
