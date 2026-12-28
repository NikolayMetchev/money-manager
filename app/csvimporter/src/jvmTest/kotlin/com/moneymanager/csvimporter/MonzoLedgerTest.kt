package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.itemsByRequest
import com.moneymanager.apiimporter.read
import com.moneymanager.apiimporter.replay
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.registerConnection
import com.moneymanager.database.saveImportStrategy
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class MonzoLedgerTest {
    @Test
    fun `personal and joint CSV exports count a shared transfer once even when reimported`() =
        runTest {
            val personal = file("Monzo", "tx_personal", "Monzo Joint", "-12")
            val joint = file("Monzo Joint", "tx_joint", "Monzo", "12")
            withInMemoryLedger { database ->
                val request = ImportRequest(listOf(personal.file, joint.file), NOW.onTestDevice())
                database.applyRequest(request).requireSaved()
                database.applyRequest(request).requireSaved()
                val legs =
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                assertEquals(mapOf("Monzo" to "-12", "Monzo Joint" to "12"), legs.associate { it.account to it.amount })
                assertEquals(2, legs.size)
            }
        }

    @Test
    fun `API own and named counterparties share their bank identity across downloads`() =
        runTest {
            val strategy = builtInStrategies.single { it.name == "Monzo" }
            withInMemoryLedger { database ->
                val id = database.saveImportStrategy(strategy.name, StrategyJson.write(strategy))
                val connection = Connection(database.registerConnection("Monzo", id), "Monzo", strategy)
                val accounts =
                    """{"accounts":[{"id":"personal","type":"uk_retail","currency":"GBP","owners":[{"preferred_name":"Alice Example","user_id":"user_test"}]},{"id":"unused","type":"uk_rewards","currency":"GBP"}]}"""
                val first =
                    """{"transactions":[{"id":"tx1","created":"2025-01-01T10:00:00Z","amount":-1000,"currency":"GBP","description":"Payment","counterparty":{"name":"EXAMPLE COMPANY","sort_code":"001122","account_number":"12345678"}}]}"""
                val second =
                    """{"transactions":[{"id":"tx2","created":"2025-01-02T10:00:00Z","amount":-2000,"currency":"GBP","description":"Payment","counterparty":{"name":"Example Company","sort_code":"001122","account_number":"12345678"}}]}"""
                val download =
                    strategy.replay(
                        listOf(
                            "https://api.monzo.com/accounts" to accounts,
                            "https://api.monzo.com/transactions?account_id=personal" to first,
                        ),
                        NOW,
                    )
                val previous = strategy.itemsByRequest(download.exchanges)
                val again =
                    strategy.replay(
                        listOf("https://api.monzo.com/transactions?account_id=personal" to second),
                        NOW,
                        previous,
                    )
                val batches = listOf(connection.read(download, NOW), connection.read(again, NOW, previous))
                database.applyRequest(ImportRequest(time = NOW.onTestDevice(), downloads = batches)).requireSaved()
                val legs =
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                val names = legs.map { it.account }.toSet()
                assertEquals(2, names.size)
                assertEquals(setOf("-10", "-20"), legs.filter { it.account == "Monzo" }.map { it.amount }.toSet())
            }
        }

    private suspend fun file(
        account: String,
        id: String,
        other: String,
        amount: String,
    ): FileReading.Read {
        val csv =
            """
            Transaction ID,Date,Time,Type,Name,Amount,Currency,Local currency,Description
            $id,01/01/2025,10:00:00,Faster payment,$other,$amount,GBP,GBP,Transfer
            """.trimIndent()
        return assertIs<FileReading.Read>(
            readFile(SourceFile("$account.csv", csv.encodeToByteArray(), AccountRecord(listOf(Fact(account)), emptyList())), NOW),
        )
    }

    private companion object {
        val NOW = Instant.parse("2026-01-01T00:00:00Z")
    }
}
