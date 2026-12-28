package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.builtin.KOINLY_CSV
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** The codes a comparison source uses are its own, so they can't take a code away from the accounts it is compared with. */
class ComparisonAssetTest {
    @Test
    fun `two coins of one code in a comparison leave the code to the exchange`() =
        runTest {
            withInMemoryLedger { database ->
                val koinly =
                    koinly(
                        mapOf("ID (read-only)" to "K1", "To Amount" to "2", "To Currency" to "ETH;3"),
                        mapOf("ID (read-only)" to "K2", "To Amount" to "7", "To Currency" to "ETH;9000"),
                    )
                database.applyRequest(ImportRequest(listOf(exchange("ETH", "ids"), koinly), AT.onTestDevice())).requireSaved()
                assertEquals(listOf("Exchange ETH 2", "Shop ETH -2"), legs(database))
                // Which of its two is that coin is for a person to say.
                assertEquals(
                    2,
                    database.read.ledgerQueries
                        .setAsideRecords()
                        .awaitAsList()
                        .size,
                )
            }
        }

    @Test
    fun `a currency has one symbol beside a comparison that also gives an id`() =
        runTest {
            withInMemoryLedger { database ->
                val koinly = koinly(mapOf("ID (read-only)" to "K1", "To Amount" to "2", "To Currency" to "GBP;12"))
                val bank = exchange("GBP", "currency")
                database.applyRequest(ImportRequest(listOf(bank, exchange("GBP", "ids"), koinly), AT.onTestDevice())).requireSaved()
                assertEquals(
                    emptyList(),
                    database.read.ledgerQueries
                        .setAsideRecords()
                        .awaitAsList(),
                )
                assertEquals(
                    1,
                    database.read.entitiesQueries
                        .entitiesOfKind("ASSET")
                        .awaitAsList()
                        .size,
                )
            }
        }

    private suspend fun legs(database: LedgerDatabase): List<String> =
        database.testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .map { "${it.account} ${it.asset} ${it.amount}" }
            .sorted()

    private suspend fun exchange(
        code: String,
        how: String,
    ): FileBatch {
        val asset = if (how == "currency") """{"currency":"{Coin}"}""" else """{"ids":{"Exchange asset code":"{Coin}"}}"""
        val strategy =
            csvStrategy(
                listOf("Date", "Coin", "Amount"),
                """[{"then":{"time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
                    "lines":{"own":{"is":"own","account":{"name":"Exchange"},"asset":$asset,"amount":"{Amount}"},
                             "other":{"is":"claimed","account":{"name":"Shop"}}}}}]""",
            )
        return batch("$how.csv", "Date,Coin,Amount\n2024-01-02,$code,2\n" + "\n".takeIf { how == "currency" }.orEmpty(), strategy)
    }

    private suspend fun koinly(vararg rows: Map<String, String>): FileBatch {
        val strategy = KOINLY_CSV
        val columns = requireNotNull(strategy.recognise).columns
        val common = mapOf("Date (UTC)" to "2024-01-02 12:30:00", "Type" to "deposit", "To Wallet (read-only)" to "Exchange;1")
        val lines = rows.map { row -> columns.joinToString(",") { (common + row)[it].orEmpty() } }
        return batch("koinly.csv", (listOf(columns.joinToString(",")) + lines).joinToString("\n"), strategy)
    }

    private suspend fun batch(
        name: String,
        content: String,
        strategy: Strategy,
    ): FileBatch = (readFile(SourceFile(name, content.encodeToByteArray()), AT, listOf(strategy)) as FileReading.Read).file

    private companion object {
        val AT = Instant.parse("2026-12-01T00:00:00Z")
    }
}
