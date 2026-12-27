package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.MoneyManagerDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

class DownloadsTest {
    @Test
    fun `requests retain safe metadata and exact response evidence`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = MoneyManagerDatabase(driver)
                val ledger = database.ledgerQueries
                val downloads = database.downloadsQueries
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = ledger.lastId().awaitAsOne()
                downloads.insertDownload(source)
                downloads.insertRequest(source, 10, "GET", "https://example.test/transactions")
                val request = ledger.lastId().awaitAsOne()
                downloads.insertPublicRequestHeader(request, "Accept", "application/json")
                assertFails { downloads.insertPublicRequestHeader(request, "Authorization", "secret") }
                assertFails { downloads.insertPublicRequestHeader(request, "X-Api-Key", "secret") }
                val header = downloads.requestHeaders(request).awaitAsOne()
                assertEquals("Accept", header.name)
                assertEquals("application/json", header.header_value)
                assertFails { downloads.recordItemError(request, "$.transactions[1]", "Bad date") }
                val response = """{"transactions":[{"amount":25},{}]}"""
                downloads.insertResponse(request, 11, response)
                downloads.recordItemError(request, "$.transactions[1]", "Bad date")
                assertEquals("Bad date", downloads.itemErrors(request).awaitAsOne().reason)
                ledger.insertRecord(source, "2026-12-01", "Payment")
                val record = ledger.lastId().awaitAsOne()
                ledger.insertLine(record, source, 0, "OWN", "Bank", "GBP", "25")
                val line = ledger.lastId().awaitAsOne()
                downloads.linkJsonPath(line, source, request, "$.transactions[0].amount")
                val evidence = downloads.jsonEvidenceForLine(line).awaitAsOne()
                assertEquals("$.transactions[0].amount", evidence.path)
                assertEquals(response, evidence.json)

                ledger.insertSource("2026-12-02T00:00:00Z")
                val other = ledger.lastId().awaitAsOne()
                downloads.insertDownload(other)
                downloads.insertRequest(other, 12, "GET", "https://example.test/transactions")
                val otherRequest = ledger.lastId().awaitAsOne()
                downloads.insertResponse(otherRequest, 13, "{}")
                assertFails { downloads.linkJsonPath(line, source, otherRequest, "$") }
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }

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
                assertEquals(10L, failed.requested_at)
                assertNull(failed.responded_at)
                assertEquals(12L, succeeded.responded_at)
                assertEquals("""{"transactions":[]}""", succeeded.response_json)
                assertEquals(12L, downloads.downloadCoverage(source).awaitAsOne().covers_until)
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }
}
