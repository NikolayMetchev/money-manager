package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Curve's two exports through the built-in Curve strategies, beside a card's statement that writes each payment through Curve
 * as `CRV*<merchant>`. Whichever comes first, each payment counts once: the card pays Curve, Curve pays the merchant it names,
 * and Curve nets to nothing. A card Curve names only by its last four digits leaves its side on Unidentified until a person
 * says whose card it is, or the card's statement meets the record.
 */
class CurveTest {
    @Test
    fun `each Curve export selects its Curve strategy by its columns`() =
        runTest {
            assertEquals(
                "Curve Transaction History CSV",
                history(historyRow("1", "2023-11-19", "ALDI", "GBP", "31.25")).batch.reading.strategy,
            )
            assertEquals("Curve CSV", transactions(transactionsRow("2026-05-02 11:05:01", "Lastpass.com", "32.31")).batch.reading.strategy)
        }

    @Test
    fun `a Wise export still selects the Wise CSV strategy beside Curve`() =
        runTest {
            assertEquals(
                "Wise CSV",
                WiseFixtures
                    .history(listOf(WiseFixtures.historyRow()))
                    .batch.reading.strategy,
            )
        }

    @Test
    fun `a Curve row passes through Curve and names the merchant the card guessed and a foreign row stands alone`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(card(cardRow("2023-11-19 21:15:00", "Crv*Amazon", "-12.99")))
                database
                    .import(
                        history(
                            historyRow("1", "2023-11-19", "AMZN Mktp UK", "GBP", "12.99"),
                            historyRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                        ),
                    )
                database.assertAmazonAndMavroni()
            }
        }

    @Test
    fun `the Curve export and then the card statement reach the same result`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(
                        history(
                            historyRow("1", "2023-11-19", "AMZN Mktp UK", "GBP", "12.99"),
                            historyRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                        ),
                    )
                database.import(card(cardRow("2023-11-19 21:15:00", "Crv*Amazon", "-12.99")))
                database.assertAmazonAndMavroni()
            }
        }

    @Test
    fun `a Curve row meets the card movement into Curve when the merchant is written differently`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(card(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")))
                database.import(
                    history(
                        historyRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"),
                        historyRow("2", "2023-11-19", "ALDI", "GBP", "31.25", card = "1142"),
                    ),
                )
                assertEquals(
                    mapOf("Card GBP" to "-22.93", "SAINSBURYS GBP" to "22.93", "ALDI GBP" to "31.25", "$UNIDENTIFIED GBP" to "-31.25"),
                    database.balances(),
                )
            }
        }

    @Test
    fun `the transactions export meets the card by its card and keeps Curve Cash in points and an overlapping export repeats nothing`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(card(cardRow("2026-05-02 11:05:08", "Crv*Lastpasscom London", "-32.31")))
                val rows =
                    listOf(
                        transactionsRow(
                            "2026-05-02 11:05:01",
                            "Lastpass.com",
                            "32.31",
                            foreign = "43.2" to "USD",
                            fees = "Weekend Currency Conversion Fee: £0.48",
                        ),
                        transactionsRow("2026-05-03 09:00:00", "Curve Cash: Deliveroo", "25", "CPT", "Curve Cash", last4 = "", type = ""),
                        transactionsRow("2026-05-04 09:00:00", "Amazon", "208", "CPT", "Curve Cash", last4 = "", foreign = "2.08" to "GBP"),
                    )
                database.import(transactions(*rows.toTypedArray()))
                database.import(transactions(*rows.reversed().toTypedArray(), name = "Transactions 20260101-20260601.csv"))
                assertEquals(
                    mapOf(
                        "Card GBP" to "-32.31",
                        "Lastpass.com GBP" to "32.31",
                        // Points never pass through Curve: earned from Curve Cashback, then spent on a merchant.
                        "Curve Cashback CPT" to "-25",
                        "Curve Cash CPT" to "-183",
                        "Amazon CPT" to "208",
                    ),
                    database.balances(),
                )
            }
        }

    @Test
    fun `saying whose card Curve names moves its side off Unidentified`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(card(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")))
                database.import(
                    history(
                        historyRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"),
                        historyRow("2", "2023-11-19", "ALDI", "GBP", "31.25", card = "1142"),
                        historyRow("3", "2023-11-20", "TESCO", "GBP", "4.10", card = "1142"),
                    ),
                )
                assertEquals("-35.35", database.balances()["$UNIDENTIFIED GBP"])
                val card =
                    database.testReads.entityReadsQueries
                        .findEntityNames("ACCOUNT", "card")
                        .awaitAsOne()
                database.addEntityFacts(card, listOf(TypedFact.AccountId(AccountIdentifier.CardLastFour("1142"))), AT.onTestDevice())
                assertEquals(
                    mapOf("Card GBP" to "-58.28", "SAINSBURYS GBP" to "22.93", "ALDI GBP" to "31.25", "TESCO GBP" to "4.1"),
                    database.balances(),
                )
            }
        }

    @Test
    fun `importing the Curve export again after the card is known changes nothing`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(card(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")))
                val curve = history(historyRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"))
                database.import(curve)
                val expected = mapOf("Card GBP" to "-22.93", "SAINSBURYS GBP" to "22.93")
                assertEquals(expected, database.balances())
                val card =
                    database.testReads.entityReadsQueries
                        .findEntityNames("ACCOUNT", "card")
                        .awaitAsOne()
                database.addEntityFacts(card, listOf(TypedFact.AccountId(AccountIdentifier.CardLastFour("7721"))), AT.onTestDevice())
                repeat(2) {
                    database.import(curve)
                    assertEquals(expected, database.balances())
                }
            }
        }

    @Test
    fun `a Curve row naming the merchant as the card does counts the payment once`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(card(cardRow("2023-11-19 21:15:00", "Crv*Amazon", "-12.99")))
                database.import(history(historyRow("1", "2023-11-19", "Amazon", "GBP", "12.99")))
                assertEquals(mapOf("Card GBP" to "-12.99", "Amazon GBP" to "12.99"), database.balances())
            }
        }

    @Test
    fun `the same Curve rows in an export of another name repeat nothing`() =
        runTest {
            withInMemoryLedger { database ->
                val rows =
                    arrayOf(
                        historyRow("1", "2023-11-19", "Amazon", "GBP", "12.99"),
                        historyRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                    )
                database.import(history(*rows))
                val first = database.balances()
                // The first column is a running number, which another export starts again.
                database
                    .import(
                        history(
                            *rows.reversed().mapIndexed { index, row -> listOf("${index + 1}") + row.drop(1) }.toTypedArray(),
                            name = "Transaction History 2024-01-01.csv",
                        ),
                    )
                assertEquals(first, database.balances())
                assertEquals(
                    mapOf("Amazon GBP" to "12.99", "Mavroni EUR" to "50", "$UNIDENTIFIED GBP" to "-12.99", "$UNIDENTIFIED EUR" to "-50"),
                    first,
                )
            }
        }

    private suspend fun LedgerDatabase.assertAmazonAndMavroni() {
        assertEquals(
            mapOf(
                // The card paid Curve, and Curve names the merchant.
                "Card GBP" to "-12.99",
                "AMZN Mktp UK GBP" to "12.99",
                // The card statement holds no euro payment, so Curve's card side waits on Unidentified.
                "Mavroni EUR" to "50",
                "$UNIDENTIFIED EUR" to "-50",
            ),
            balances(),
        )
    }

    private suspend fun LedgerDatabase.import(file: FileBatch) {
        val result = applyRequest(ImportRequest(listOf(file), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    /** Every counted balance that isn't zero, by account and asset: `"Card GBP"`. */
    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    private suspend fun history(
        vararg rows: List<String>,
        name: String = "Transaction History 2023-11-19.csv",
    ): FileBatch = read(name, HISTORY_COLUMNS, rows.toList(), builtInStrategies)

    private suspend fun transactions(
        vararg rows: List<String>,
        name: String = "Transactions 20260101-20260505.csv",
    ): FileBatch = read(name, TRANSACTIONS_COLUMNS, rows.toList(), builtInStrategies)

    private suspend fun card(vararg rows: List<String>): FileBatch =
        read("card_transactions_record_20231120_210200.csv", CARD_COLUMNS, rows.toList(), listOf(StrategyJson.read(CARD)))

    private suspend fun read(
        name: String,
        columns: List<String>,
        rows: List<List<String>>,
        strategies: List<Strategy>,
    ): FileBatch {
        val csv = (listOf(columns) + rows).joinToString("\n") { row -> row.joinToString(",") { if (',' in it) "\"$it\"" else it } }
        val read = readFile(SourceFile(name, csv.encodeToByteArray()), AT, strategies)
        return assertIs<FileReading.Read>(read, "$read").file.also { file ->
            assertTrue(file.batch.records.isNotEmpty(), "$read")
        }
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-12-20T00:00:00Z")
        const val UNIDENTIFIED = "Unidentified"

        val HISTORY_COLUMNS =
            listOf("", "Created Date", "Merchant Name", "Funding Card Last 4 Digits", "Merchant MCC Code", "Txn Currency", "Txn Amount")
        val TRANSACTIONS_COLUMNS =
            listOf(
                "Export Format",
                "Date (YYYY-MM-DD as UTC)",
                "Time (HH:MM:SS as UTC)",
                "Merchant",
                "Txn Amount (Funding Card)",
                "Txn Currency (Funding Card)",
                "Txn Amount (Foreign Spend)",
                "Txn Currency (Foreign Spend)",
                "Card Name",
                "Card Last 4 Digits",
                "Type",
                "Category",
                "Notes",
                "Fees",
            )
        val CARD_COLUMNS = listOf("Timestamp (UTC)", "Transaction Description", "Currency", "Amount")

        /** A card in pounds whose statement says where each payment went. */
        val CARD =
            """
            {
              "name": "A card",
              "recognise": { "kind": "csv", "columns": ${CARD_COLUMNS.joinToString(",", "[", "]") { "\"$it\"" }} },
              "rules": [
                {
                  "then": {
                    "time": { "read": "{Timestamp (UTC)}", "formats": ["yyyy-MM-dd HH:mm:ss"], "zone": "UTC" },
                    "description": "{Transaction Description}",
                    "lines": {
                      "own": { "is": "own", "account": { "name": "Card" }, "asset": { "currency": "{Currency}" }, "amount": "{Amount}" },
                      "other": { "is": "claimed", "account": { "name": "{Transaction Description}" }, "amount": "-{Amount}" }
                    }
                  }
                }
              ]
            }
            """

        fun cardRow(
            timestamp: String,
            description: String,
            amount: String,
        ) = listOf(timestamp, description, "GBP", amount)

        @Suppress("LongParameterList")
        fun historyRow(
            index: String,
            date: String,
            merchant: String,
            currency: String,
            amount: String,
            card: String = "7721",
        ) = listOf(index, date, merchant, card, "5411", currency, amount)

        @Suppress("LongParameterList")
        fun transactionsRow(
            timestamp: String,
            merchant: String,
            amount: String,
            currency: String = "GBP",
            cardName: String = "Visa Debit",
            last4: String = "7721",
            type: String = "Personal",
            foreign: Pair<String, String> = "" to "",
            fees: String = "",
        ): List<String> {
            val [date, time] = timestamp.split(" ")
            return listOf(
                "CSV",
                date,
                time,
                merchant,
                amount,
                currency,
                foreign.first,
                foreign.second,
                cardName,
                last4,
                type,
                "Shopping",
                "",
                fees,
            )
        }
    }
}
