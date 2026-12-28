package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.WiseFixtures.AT
import com.moneymanager.csvimporter.WiseFixtures.account
import com.moneymanager.csvimporter.WiseFixtures.accounts
import com.moneymanager.csvimporter.WiseFixtures.balances
import com.moneymanager.csvimporter.WiseFixtures.descriptions
import com.moneymanager.csvimporter.WiseFixtures.history
import com.moneymanager.csvimporter.WiseFixtures.historyRow
import com.moneymanager.csvimporter.WiseFixtures.import
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Gap
import com.moneymanager.domain.model.GapKind
import com.moneymanager.importer.renameEntity
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Wise's transaction history, through the built-in Wise CSV strategy. */
class WiseHistoryTest {
    @Test
    fun `money out goes from the Wise account to the payee`() =
        runTest {
            assertEquals(mapOf("Wise EUR" to "-22.1", "Harbour Cafe EUR" to "22.1"), booked(historyRow()))
        }

    @Test
    fun `money in comes from the payer into the Wise account`() =
        runTest {
            val row =
                historyRow(
                    direction = "IN",
                    sourceName = "Sam Jones",
                    sourceAmount = "2500.0",
                    sourceCurrency = "GBP",
                    targetName = "Alex Smith",
                    targetAmount = "2500.0",
                    targetCurrency = "GBP",
                )
            assertEquals(mapOf("Wise GBP" to "2500", "Sam Jones GBP" to "-2500"), booked(row))
        }

    @Test
    fun `a conversion between two balances is a trade inside the Wise account`() =
        runTest {
            val row =
                historyRow(
                    id = "BALANCE-1",
                    sourceAmount = "100.00",
                    targetName = "Alex Smith",
                    targetAmount = "85.00",
                    targetCurrency = "GBP",
                )
            val record = history(listOf(row)).batch.records.single()
            assertTrue(record.lines.all { it.exchanged })
            assertEquals(mapOf("Wise EUR" to "-100", "Wise GBP" to "85"), booked(row))
        }

    @Test
    fun `money sent abroad to someone else is a transfer in the sending currency`() =
        runTest {
            val row =
                historyRow(
                    sourceAmount = "89.19",
                    sourceCurrency = "GBP",
                    targetName = "Sam Jones",
                    targetAmount = "200.0",
                    targetCurrency = "BGN",
                )
            assertTrue(
                history(listOf(row))
                    .batch.records
                    .single()
                    .lines
                    .none { it.exchanged },
            )
            assertEquals(mapOf("Wise GBP" to "-89.19", "Sam Jones GBP" to "89.19"), booked(row))
        }

    @Test
    fun `interest paid by Wise comes from Wise Interest`() =
        runTest {
            val row =
                historyRow(direction = "IN", sourceName = "Wise", sourceAmount = "1.14", targetName = "Alex Smith", targetAmount = "1.14")
            assertEquals(mapOf("Wise Interest EUR" to "-1.14", "Wise EUR" to "1.14"), booked(row))
        }

    @Test
    fun `an assets fee is paid to the Wise account's fees and leaves the interest it was charged on for a person`() =
        runTest {
            val row =
                historyRow(
                    id = "ACCRUAL_CHARGE-18326272",
                    sourceName = "",
                    sourceAmount = "0.06",
                    sourceFee = "",
                    targetName = "TransferWise",
                    targetAmount = "0.06",
                    reference = "Assets fee 18326272",
                )
            val record = history(listOf(row)).batch.records.single()
            assertEquals("Assets fee 18326272", record.description)
            assertEquals(listOf(Gap("Interest earned", GapKind.EVENT)), record.gaps)
            assertEquals(mapOf("Wise EUR" to "-0.06", "Wise Fees EUR" to "0.06"), booked(row))
        }

    @Test
    fun `a charge that carries a fee of its own pays both`() =
        runTest {
            val row =
                historyRow(
                    id = "ACCRUAL_CHARGE-1",
                    sourceName = "",
                    sourceAmount = "0.06",
                    sourceFee = "0.01",
                    targetName = "TransferWise",
                    targetAmount = "0.07",
                )
            assertEquals(mapOf("Wise EUR" to "-0.07", "Wise Fees EUR" to "0.07"), booked(row))
        }

    @Test
    fun `a card order paid to TransferWise is a fee too`() =
        runTest {
            withInMemoryLedger { database ->
                val row =
                    historyRow(
                        id = "CARD_ORDER-20174217",
                        sourceAmount = "9.00",
                        sourceFee = "",
                        sourceCurrency = "GBP",
                        targetName = "TransferWise",
                        targetAmount = "9.00",
                        targetCurrency = "GBP",
                    )
                database.import(history(listOf(row)))
                assertEquals(mapOf("Wise GBP" to "-9", "Wise Fees GBP" to "9"), database.balances())
                assertTrue("TransferWise" !in database.accounts())
            }
        }

    @Test
    fun `a fee on money out is a fee of its own and not part of the payment`() =
        runTest {
            val row =
                historyRow(
                    id = "CARD_TRANSACTION-3683129415",
                    sourceAmount = "200.00",
                    sourceFee = "7.29",
                    targetName = "Corner Shop",
                    targetAmount = "207.29",
                )
            assertEquals(mapOf("Wise EUR" to "-207.29", "Corner Shop EUR" to "200", "Wise Fees EUR" to "7.29"), booked(row))
        }

    @Test
    fun `money in never pays a fee`() =
        runTest {
            val row =
                historyRow(
                    direction = "IN",
                    sourceName = "Sam Jones",
                    sourceAmount = "99.00",
                    sourceFee = "1.00",
                    sourceCurrency = "GBP",
                    targetName = "Alex Smith",
                    targetAmount = "99.00",
                    targetCurrency = "GBP",
                )
            assertEquals(mapOf("Wise GBP" to "99", "Sam Jones GBP" to "-99"), booked(row))
        }

    @Test
    fun `money sent abroad pays its fee in the sending currency and keeps the exchange rate`() =
        runTest {
            val row =
                historyRow(
                    sourceAmount = "89.19",
                    sourceFee = "1.18",
                    sourceCurrency = "GBP",
                    targetName = "Sam Jones",
                    targetAmount = "200.0",
                    targetCurrency = "BGN",
                    exchangeRate = "2.24251",
                    reference = "Birthday",
                )
            assertEquals(
                "2.24251",
                history(listOf(row))
                    .batch.records
                    .single()
                    .attributes["Exchange rate"],
            )
            assertEquals(mapOf("Wise GBP" to "-90.37", "Sam Jones GBP" to "89.19", "Wise Fees GBP" to "1.18"), booked(row))
        }

    @Test
    fun `a refunded row that moves nothing is left out`() =
        runTest {
            val row = historyRow(id = "CARD_TRANSACTION-3064849936", status = "REFUNDED", sourceAmount = "0.00", targetAmount = "0.00")
            assertTrue(history(listOf(row)).batch.records.isEmpty())
        }

    @Test
    fun `the time is read in UTC`() =
        runTest {
            val record = history(listOf(historyRow(createdOn = "2026-06-02 15:12:22"))).batch.records.single()
            assertEquals(EventTime.Exact(Instant.parse("2026-06-02T15:12:22Z")), record.time)
        }

    @Test
    fun `the same row in a second file is the same payment`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(history(listOf(historyRow())))
                database.import(history(listOf(historyRow()), name = "transaction-history 2.csv"))
                assertEquals(mapOf("Wise EUR" to "-22.1", "Harbour Cafe EUR" to "22.1"), database.balances())
            }
        }

    @Test
    fun `a row whose reference changed is the same payment told again`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(history(listOf(historyRow())))
                database.import(history(listOf(historyRow(reference = "Lunch")), name = "transaction-history 2.csv"))
                assertEquals(mapOf("Wise EUR" to "-22.1", "Harbour Cafe EUR" to "22.1"), database.balances())
                assertTrue("Lunch" in database.descriptions())
                assertEquals(
                    1,
                    database.testReads.ledgerReadsQueries
                        .transactionsForAccount("Wise")
                        .awaitAsList()
                        .map { it.id }
                        .distinct()
                        .size,
                )
            }
        }

    @Test
    fun `a card payment takes the balance statement's id and other ids are kept`() =
        runTest {
            val ids =
                history(listOf("CARD_TRANSACTION-3683129415", "CARD_ORDER-1", "TRANSFER-2").map { historyRow(id = it) })
                    .batch.records
                    .map { record -> record.identifiers.single().value }
            assertEquals(listOf("CARD-3683129415", "CARD_ORDER-1", "TRANSFER-2"), ids)
        }

    @Test
    fun `the Wise account is made by the first import`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(history(listOf(historyRow(sourceCurrency = "BGN", targetCurrency = "BGN"))))
                assertEquals("-22.1", database.balances()["Wise BGN"])
                assertEquals(setOf("Wise", "Harbour Cafe"), database.accounts().toSet())
            }
        }

    @Test
    fun `the Wise account keeps its rows once a person renames it`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(history(listOf(historyRow())))
                database.renameEntity(database.account("Wise"), "My Wise", AT.onTestDevice())
                database
                    .import(history(listOf(historyRow(id = "TRANSFER-2", targetName = "Sam Jones")), name = "transaction-history 2.csv"))
                assertEquals(setOf("My Wise", "Harbour Cafe", "Sam Jones"), database.accounts().toSet())
            }
        }

    @Test
    fun `every account a file names is made`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(history(listOf(historyRow(), historyRow(id = "TRANSFER-2", targetName = "Sam Jones"))))
                assertEquals(setOf("Wise", "Harbour Cafe", "Sam Jones"), database.accounts().toSet())
            }
        }

    private suspend fun booked(vararg rows: List<String>): Map<String, String> =
        withInMemoryLedger { database ->
            database.import(history(rows.toList()))
            database.balances()
        }
}
