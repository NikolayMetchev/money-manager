package com.moneymanager.sqlite3.driver

import app.cash.sqldelight.db.QueryResult
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFails
import kotlin.test.assertFalse

class FailedQueryCloseTest {
    // Windows refuses to delete an open file. Elsewhere this only shows that closing works; see ClosedFileTest.
    @Test
    fun a_database_can_be_deleted_after_a_query_that_failed() {
        val file = Path(SystemTemporaryDirectory, "failed-${Random.nextLong().toULong()}.db")
        val driver = fileSqliteDriver(file, busyTimeoutMillis = 1000, writeAheadLog = false)
        driver.execute(null, "CREATE TABLE thing (id INTEGER PRIMARY KEY)", 0)
        assertFails {
            driver.executeQuery(null, "SELECT abs(-9223372036854775808)", { QueryResult.Value(it.next().value) }, 0)
        }

        driver.close()

        SystemFileSystem.delete(file)
        assertFalse(SystemFileSystem.exists(file))
    }
}
