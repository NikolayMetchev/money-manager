package com.moneymanager.database

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.MoneyManagerDatabase
import kotlinx.io.files.Path
import kotlin.test.assertTrue

internal fun assertNoProblems(problems: List<String>) {
    assertTrue(problems.isEmpty(), problems.joinToString("\n"))
}

internal suspend fun <T> withCheckedInMemoryLedger(block: suspend (MoneyManagerDatabase) -> T): T =
    JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
        driver.execute(null, "PRAGMA foreign_keys = ON", 0)
        MoneyManagerDatabase.Schema.create(driver).await()
        val database = MoneyManagerDatabase(driver)
        val result = block(database)
        assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
        result
    }

internal suspend fun <T> withCheckedFileLedger(
    path: Path,
    block: suspend (MoneyManagerDatabase) -> T,
): T {
    val result =
        withFileLedger(path) { database ->
            val value = block(database)
            assertNoProblems(database.integrityProblems())
            value
        }
    JdbcSqliteDriver("jdbc:sqlite:$path").use { driver ->
        assertNoProblems(foreignKeyProblems(driver))
    }
    return result
}
