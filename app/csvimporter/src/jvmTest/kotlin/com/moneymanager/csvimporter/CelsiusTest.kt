package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.EventTime
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/** Celsius Network's transaction export through the built-in Celsius CSV strategy: one wallet, signed amounts, UTC. */
class CelsiusTest {
    @Test
    fun `money in and out moves on the Celsius account in UTC`() =
        runTest {
            val file = export(DEPOSIT, REWARD, PROMO, RETRIED)
            assertEquals("Celsius CSV", file.batch.reading.strategy)
            val records = file.batch.records
            assertEquals(
                listOf("2022-06-11T22:38:00Z", "2022-07-14T00:00:00Z", "2022-07-15T12:30:00Z", "2022-04-28T23:56:00Z")
                    .map { EventTime.Exact(Instant.parse(it)) },
                records.map { it.time },
            )
            withInMemoryLedger { database ->
                database.import(export(DEPOSIT, REWARD, PROMO, RETRIED))
                assertEquals(
                    mapOf(
                        "Celsius Network ETH" to "1.500001206275885505",
                        "Celsius Rewards ETH" to "-0.500001206275885505",
                        "$UNIDENTIFIED ETH" to "-1",
                    ),
                    database.balances(),
                )
            }
        }

    @Test
    fun `a reward keeps every decimal place of its coin`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(REWARD))
                assertEquals("0.000001206275885505", database.balances().getValue("Celsius Network ETH"))
            }
        }

    @Test
    fun `a withdrawal Celsius never confirmed stays on record out of the balance`() =
        runTest {
            assertEquals(3, export(DEPOSIT, UNCONFIRMED, RETRIED).batch.records.size)
            withInMemoryLedger { database ->
                database.import(export(DEPOSIT, UNCONFIRMED, RETRIED))
                assertEquals("1", database.balances().getValue("Celsius Network ETH"))
            }
        }

    @Test
    fun `re-importing changes nothing`() =
        runTest {
            withInMemoryLedger { database ->
                val all = arrayOf(DEPOSIT, REWARD, PROMO, UNCONFIRMED, RETRIED)
                database.import(export(*all))
                val before = database.balances()
                database.import(export(*all))
                assertEquals(before, database.balances())
            }
        }

    private suspend fun LedgerDatabase.import(vararg files: FileBatch) {
        val result = applyRequest(ImportRequest(files.toList(), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    /** Every counted balance that isn't zero, by account and asset: `"Celsius Network ETH"`. */
    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    private suspend fun export(vararg rows: List<String>): FileBatch {
        val text = (listOf(HEADER) + rows.map { row -> row.joinToString(",") { "\"$it\"" } }).joinToString("\n")
        return assertIs<FileReading.Read>(readFile(SourceFile(NAME, text.encodeToByteArray()), AT)).file
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-12-20T00:00:00Z")
        const val UNIDENTIFIED = "Unidentified"
        const val NAME = "transactions-export-1.csv"
        const val HEADER =
            "Internal id, Date and time, Transaction type, Coin type, Coin amount, USD Value, Original Reward Coin, " +
                "Reward Amount In Original Coin, Confirmed"

        fun row(
            id: String,
            time: String,
            type: String,
            amount: String,
            confirmed: String = "Yes",
        ) = listOf(id, time, type, "ETH", amount, "1.5", if ("Reward" in type) "ETH" else "", "", confirmed)

        val DEPOSIT = row("1", "June 11, 2022 10:38 PM", "Transfer", "4")
        val REWARD = row("2", "July 14, 2022 12:00 AM", "Reward", "0.000001206275885505")
        val PROMO = row("3", "July 15, 2022 12:30 PM", "Promo Code Reward", "0.5")
        val UNCONFIRMED = row("4", "April 28, 2022 11:28 PM", "Withdrawal", "-3", confirmed = "No")
        val RETRIED = row("5", "April 28, 2022 11:56 PM", "Withdrawal", "-3")
    }
}
