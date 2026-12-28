package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.test.database.read.testReads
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
                val database = LedgerDatabase(driver)
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val downloadsReads = database.read.downloadsQueries
                val testDownloadsReads = database.testReads.sourceReadsQueries
                val downloadsWrites = database.write.downloadsQueries
                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                val source = ledgerReads.lastId().awaitAsOne()
                downloadsWrites.insertDownload(source)
                downloadsWrites.insertRequest(source, 10, "GET", "https://example.test/transactions")
                val request = ledgerReads.lastId().awaitAsOne()
                downloadsWrites.insertPublicRequestHeader(request, "Accept", "application/json")
                assertFails { downloadsWrites.insertPublicRequestHeader(request, "Authorization", "secret") }
                assertFails { downloadsWrites.insertPublicRequestHeader(request, "X-Api-Key", "secret") }
                val header = downloadsReads.requestHeaders(request).awaitAsOne()
                assertEquals("Accept", header.name)
                assertEquals("application/json", header.header_value)
                assertFails { downloadsWrites.recordItemError(request, "$.transactions[1]", "Bad date") }
                val response = """{"transactions":[{"amount":25},{}]}"""
                downloadsWrites.insertResponse(request, 11, response)
                downloadsWrites.recordItemError(request, "$.transactions[1]", "Bad date")
                assertEquals("Bad date", downloadsReads.itemErrors(request).awaitAsOne().reason)
                ledgerWrites.insertRecord(source, "2026-12-01", "Payment")
                val record = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertLine(record, source, 0, "OWN", "Bank", "GBP", "25")
                val line = ledgerReads.lastId().awaitAsOne()
                downloadsWrites.linkJsonPath(line, source, request, "$.transactions[0].amount")
                val evidence = testDownloadsReads.jsonEvidenceForLine(line).awaitAsOne()
                assertEquals("$.transactions[0].amount", evidence.path)
                assertEquals(response, evidence.json)

                ledgerWrites.insertSource("2026-12-02T00:00:00Z")
                val other = ledgerReads.lastId().awaitAsOne()
                downloadsWrites.insertDownload(other)
                downloadsWrites.insertRequest(other, 12, "GET", "https://example.test/transactions")
                val otherRequest = ledgerReads.lastId().awaitAsOne()
                downloadsWrites.insertResponse(otherRequest, 13, "{}")
                assertFails { downloadsWrites.linkJsonPath(line, source, otherRequest, "$") }
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }

    @Test
    fun `failed requests have no response and coverage only advances`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val downloadsReads = database.read.downloadsQueries
                val testDownloadsReads = database.testReads.sourceReadsQueries
                val downloadsWrites = database.write.downloadsQueries
                database.write.ledgerQueries.insertSource("2026-12-01T00:00:00Z")
                val source =
                    database.read.ledgerQueries
                        .lastId()
                        .awaitAsOne()
                downloadsWrites.insertDownload(source)
                downloadsWrites.insertRequest(source, 10, "GET", "https://example.test/transactions")
                downloadsWrites.insertRequest(source, 11, "GET", "https://example.test/transactions")
                val completed =
                    database.read.ledgerQueries
                        .lastId()
                        .awaitAsOne()
                downloadsWrites.insertResponse(completed, 12, """{"transactions":[]}""")
                downloadsWrites.saveCoverage(source, "transactions", 12)
                downloadsWrites.saveCoverage(source, "transactions", 9)

                val [failed, succeeded] = testDownloadsReads.requestsForDownload(source).awaitAsList()
                assertNull(failed.response_json)
                assertEquals(10L, failed.requested_at)
                assertNull(failed.responded_at)
                assertEquals(12L, succeeded.responded_at)
                assertEquals("""{"transactions":[]}""", succeeded.response_json)
                assertEquals(12L, downloadsReads.downloadCoverage(source).awaitAsOne().covers_until)
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }
}
