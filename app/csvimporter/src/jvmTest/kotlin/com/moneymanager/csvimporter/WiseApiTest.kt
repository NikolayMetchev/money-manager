package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.Download
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.read
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.registerConnection
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Wise's API: profiles, their balances, and each balance's statement, through the built-in Wise strategy. */
class WiseApiTest {
    private val strategy = builtInStrategies.single { it.name == "Wise" }

    @Test
    fun `profiles balances and statements import into the Wise account once however many windows replay them`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            val download = downloader(strategy, server, NOW, TOKEN).download()
            assertTrue(download.errors.isEmpty(), "${download.errors}")
            val statements = server.calls.filter { "statement.json" in it.url }
            assertTrue(statements.size > 1, "the statement is asked for in windows")
            assertEquals("GBP", statements.first().parameter("currency"))
            withInMemoryLedger { database ->
                database.import(download)
                assertEquals(mapOf("Wise" to "487.66", "Alice Example" to "-500", "Coffee Shop Ltd" to "12.34"), database.balances())
            }
        }

    @Test
    fun `a profile outside the countries Wise gives statements to downloads no statements and makes no accounts`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call, country = "GB") }
            val download = downloader(strategy, server, NOW, TOKEN).download()
            assertTrue(server.calls.none { "statement.json" in it.url })
            withInMemoryLedger { database ->
                database.import(download)
                assertTrue(
                    database.read.entitiesQueries
                        .entitiesOfKind("ACCOUNT")
                        .awaitAsList()
                        .isEmpty(),
                )
            }
        }

    @Test
    fun `the profile holder is a person who owns the Wise account`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, TOKEN).download()
            withInMemoryLedger { database ->
                database.import(download)
                val ada =
                    database.read.entitiesQueries
                        .entitiesOfKind("PERSON")
                        .awaitAsList()
                        .single { it.name == "Ada Lovelace" }
                val owners =
                    database.read.entitiesQueries
                        .ownersOf(database.account())
                        .awaitAsList()
                assertEquals(listOf(ada.id), owners.map { it.person_id })
            }
        }

    @Test
    fun `the profile holder is the person of that name a person made and gains the Wise profile id`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, TOKEN).download()
            withInMemoryLedger { database ->
                val ada = database.createEntity(EntityKind.PERSON, "Ada Lovelace", NOW.onTestDevice())
                database.import(download)
                val people =
                    database.read.entitiesQueries
                        .entitiesOfKind("PERSON")
                        .awaitAsList()
                assertEquals(listOf(ada), people.filter { it.name == "Ada Lovelace" }.map { it.id })
                assertTrue(
                    PROFILE_ID in
                        database.read.entitiesQueries
                            .identifiersOf(ada)
                            .awaitAsList()
                            .map { it.identifier_value },
                )
            }
        }

    @Test
    fun `a second download asks only for the window the first did not cover`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            val first = downloader(strategy, server, NOW, TOKEN).download()
            val firstStatements = server.calls.count { "statement.json" in it.url }
            server.calls.clear()
            downloader(strategy, server, NOW, TOKEN).download(coverage = first.coverage)
            assertTrue(firstStatements > 1)
            assertEquals(1, server.calls.count { "statement.json" in it.url })
        }

    @Test
    fun `a full download ignores what earlier downloads covered`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            val first = downloader(strategy, server, NOW, TOKEN).download()
            val firstStatements = server.calls.count { "statement.json" in it.url }
            server.calls.clear()
            downloader(strategy, server, NOW, TOKEN).download(coverage = first.coverage, full = true)
            assertEquals(firstStatements, server.calls.count { "statement.json" in it.url })
        }

    @Test
    fun `a statement the server refuses moves no coverage`() =
        runTest {
            val server =
                FakeServer { call, _ ->
                    if ("statement.json" in call.url) HttpReply(SERVER_ERROR, """{ "error": "server exploded" }""") else answer(call)
                }
            val download = downloader(strategy, server, NOW, TOKEN).download()
            assertTrue(download.errors.isNotEmpty())
            assertTrue(download.coverage.keys.none { it.startsWith("statements") }, "${download.coverage}")
        }

    private fun answer(
        call: HttpCall,
        country: String = "US",
    ): HttpReply =
        when {
            "statement.json" in call.url -> ok(STATEMENT)
            "/balances" in call.url -> ok(BALANCES)
            "/v1/addresses/" in call.url -> ok("""{ "id": $ADDRESS_ID, "details": { "country": "$country" } }""")
            else -> ok(PROFILES)
        }

    private suspend fun LedgerDatabase.import(download: Download) {
        val id = saveImportStrategy(strategy.name, StrategyJson.write(strategy))
        val connection = Connection(registerConnection("Wise", id), "Wise", strategy)
        val result = applyRequest(ImportRequest(time = NOW.onTestDevice(), downloads = listOf(connection.read(download, NOW, emptyMap()))))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { it.account }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    private suspend fun LedgerDatabase.account(): Long =
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .single { it.name == "Wise" }
            .id

    private companion object {
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
        val TOKEN = mapOf("token" to "test-token")
        const val SERVER_ERROR = 500
        const val PROFILE_ID = "111"
        const val ADDRESS_ID = "333"
        const val PROFILES =
            """[{ "id": $PROFILE_ID, "type": "personal",
                  "details": { "firstName": "Ada", "lastName": "Lovelace", "primaryAddress": $ADDRESS_ID } }]"""
        const val BALANCES = """[{ "id": 222, "currency": "GBP", "name": null, "type": "STANDARD" }]"""

        // Money in from Alice Example, and money out to Coffee Shop Ltd, whose amount is already signed.
        const val STATEMENT =
            """
            { "transactions": [
              { "type": "CREDIT", "date": "2026-06-02T14:30:00.000Z", "amount": { "value": 500.00, "currency": "GBP" },
                "details": { "type": "DEPOSIT", "description": "Received from Alice", "senderName": "Alice Example" },
                "referenceNumber": "TRANSFER-1001" },
              { "type": "DEBIT", "date": "2026-06-03T09:15:00.000Z", "amount": { "value": -12.34, "currency": "GBP" },
                "details": { "type": "CARD", "description": "Coffee at shop", "merchant": { "name": "Coffee Shop Ltd" } },
                "referenceNumber": "CARD-2002" }
            ] }
            """
    }
}
