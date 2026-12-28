package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.previewRequest
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class DownloadStorageTest {
    @Test
    fun `a download previews and keeps its responses item errors and line evidence together`() =
        runTest {
            withInMemoryLedger { database ->
                database.saveImportStrategy("Bank", definition)
                val now = Instant.parse("2026-06-01T00:00:00Z")
                val connections = Connections(database, unlockedCredentialVault()) { now }
                val connection = connections.register("Alice", "Bank")
                val server =
                    FakeServer { _, before ->
                        if (before == 0) {
                            HttpReply(429, "{}", mapOf("retry-after" to "0"))
                        } else {
                            ok("""{"payments":[{"id":"p","date":"2026-05-02","amount":"-5","account":"Bank"},{"id":"bad"}]}""")
                        }
                    }
                val download = connections.prepareDownload(connection, server)
                val request = ImportRequest(time = now.onTestDevice(), downloads = listOf(download.batch))
                val preview = database.previewRequest(request)
                assertEquals(RequestStatus.READY, preview.report.status)
                assertTrue(
                    database.read.strategiesQueries
                        .downloadsForConnection(connection.id)
                        .awaitAsList()
                        .isEmpty(),
                )
                val saved = preview.confirm()
                assertEquals(RequestStatus.SAVED, saved.status)
                assertEquals(1, saved.transactionsMade.size)
                assertEquals(1, saved.sources.single().unreadRows)
                val source =
                    database.read.strategiesQueries
                        .downloadsForConnection(connection.id)
                        .awaitAsOne()
                val requests =
                    database.testReads.sourceReadsQueries
                        .requestsForDownload(source)
                        .awaitAsList()
                assertEquals(2, requests.size)
                val response = requests.single { it.response_json != null }
                assertEquals(
                    "$.payments[1]",
                    database.read.downloadsQueries
                        .itemErrors(response.id)
                        .awaitAsOne()
                        .path,
                )
                val record =
                    database.read.reportQueries
                        .reportRecordLines()
                        .awaitAsList()
                        .first()
                        .record_id
                val line =
                    database.read.ledgerQueries
                        .recordLines(record)
                        .awaitAsList()
                        .first()
                        .id
                assertTrue(
                    database.testReads.sourceReadsQueries
                        .jsonEvidenceForLine(line)
                        .awaitAsList()
                        .any { it.path == "$.payments[0].amount" },
                )
                assertFalse(database.applyRequest(request).changed)
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a saved download advances only the coverage of its own connection`() =
        runTest {
            withInMemoryLedger { database ->
                database.saveImportStrategy(
                    "Bank",
                    """{"api":{"url":"https://bank.example"},"requests":[{"name":"items","path":"/items",
                        "items":"items","rules":$FETCH_ONLY,
                        "window":{"from":"start","to":"end","days":30,"goBack":365}}]}""",
                )
                var now = Instant.parse("2026-06-01T00:00:00Z")
                val connections = Connections(database, unlockedCredentialVault()) { now }
                val alice = connections.register("Alice", "Bank")
                val bob = connections.register("Bob", "Bank")
                val first = FakeServer { _, _ -> ok("""{"items":[]}""") }
                val downloaded = connections.prepareDownload(alice, first)
                val saved = database.applyRequest(ImportRequest(time = now.onTestDevice(), downloads = listOf(downloaded.batch)))
                assertEquals(RequestStatus.SAVED, saved.status)
                now += 10.days
                val second = FakeServer { _, _ -> ok("""{"items":[]}""") }
                val other = FakeServer { _, _ -> ok("""{"items":[]}""") }
                connections.prepareDownload(alice, second)
                connections.prepareDownload(bob, other)
                assertTrue(first.calls.size > 10)
                assertTrue(second.calls.size <= 2)
                assertTrue(other.calls.size > 10)
            }
        }

    private val definition =
        """
        {
          "api": {"url":"https://bank.example"},
          "requests":[{"name":"payments","path":"/payments","items":"payments","rules":[{"then":{
            "time":{"read":"{date}","formats":["yyyy-MM-dd"]},
            "description":"{id}",
            "lines":{"own":{"is":"own","account":{"name":"{account}"},"asset":{"currency":"GBP"},"amount":"{amount}"},
                    "other":{"is":"claimed","account":{"name":"Shop"}}}
          }}]}]
        }
        """.trimIndent()
}
