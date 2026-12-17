package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DownloadsTest {
    @Test
    fun `failed requests have no response and coverage only advances`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = MoneyManagerDatabase(driver)
                val downloads = database.downloadsQueries
                database.ledgerQueries.insertSource("2026-12-01T00:00:00Z")
                val source = database.ledgerQueries.lastId().awaitAsOne()
                downloads.insertDownload(source)
                downloads.insertRequest(source, 10, "GET", "https://example.test/transactions")
                downloads.insertRequest(source, 11, "GET", "https://example.test/transactions")
                val completed = database.ledgerQueries.lastId().awaitAsOne()
                downloads.insertResponse(completed, 12, """{"transactions":[]}""")
                downloads.saveCoverage(source, "transactions", 12)
                downloads.saveCoverage(source, "transactions", 9)

                val [failed, succeeded] = downloads.requestsForDownload(source).awaitAsList()
                assertNull(failed.response_json)
                assertEquals("""{"transactions":[]}""", succeeded.response_json)
                assertEquals(12L, downloads.downloadCoverage(source).awaitAsOne().covers_until)
            }
        }
}
