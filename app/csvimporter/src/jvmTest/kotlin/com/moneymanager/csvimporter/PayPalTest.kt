package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * PayPal's activity download through the built-in PayPal CSV strategy, beside a card's statement that writes the payments it
 * made through PayPal as `PAYPAL *<merchant>`, some of them through Curve too. Whichever comes first, each payment counts
 * once: the card pays PayPal, and PayPal pays whoever it names, in the currency it paid.
 */
class PayPalTest {
    @Test
    fun `a PayPal export selects the PayPal CSV strategy by its columns`() =
        runTest {
            assertEquals("PayPal CSV", payPal(PAYPAL_FILE).batch.reading.strategy)
            assertEquals("PayPal CSV", payPal(LEGACY_FILE, columns = LEGACY_COLUMNS).batch.reading.strategy)
        }

    @Test
    fun `the card statement and then the PayPal export count each payment once`() =
        runTest {
            withInMemoryLedger { database ->
                database.curve()
                database.import(card(CARD_FILE))
                database.import(payPal(PAYPAL_FILE))
                database.assertEachPaymentCountedOnce()
            }
        }

    @Test
    fun `the PayPal export and then the card statement count each payment once`() =
        runTest {
            withInMemoryLedger { database ->
                database.curve()
                database.import(payPal(PAYPAL_FILE))
                database.import(card(CARD_FILE))
                database.assertEachPaymentCountedOnce()
            }
        }

    @Test
    fun `the PayPal export alone leaves the card money on Unidentified`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(payPal(PAYPAL_FILE.take(CARD_FUNDED_ROWS)))
                assertEquals(
                    mapOf(
                        "UBER PAYMENTS UK LIMITED GBP" to "21.92",
                        "Uber Technologies, Inc USD" to "4.04",
                        "Pret-a-Portrait Ltd GBP" to "17.39",
                        "$UNIDENTIFIED GBP" to "-42.45",
                    ),
                    database.balances(),
                )
            }
        }

    @Test
    fun `times are read in the zone their abbreviation names`() =
        runTest {
            val records = payPal(PAYPAL_FILE).batch.records
            // "17/10/2025 09:57:32 BST" is 08:57:32 UTC, and "02/11/2025 11:55:15 GMT" is UTC already.
            assertEquals(
                EventTime.Exact(Instant.parse("2025-10-17T08:57:32Z")),
                records.first { it.description == "Pret-a-Portrait Ltd" }.time,
            )
            assertEquals(
                EventTime.Exact(Instant.parse("2025-11-02T11:55:15Z")),
                records.first { it.description == "UBER PAYMENTS UK LIMITED" }.time,
            )
        }

    @Test
    fun `a foreign card charge and the PayPal export count the payment once in either order`() =
        runTest {
            for (cardFirst in listOf(true, false)) {
                withInMemoryLedger { database ->
                    val files = listOf(card(FOREIGN_CARD_FILE), payPal(FOREIGN_PAYPAL_FILE))
                    for (file in if (cardFirst) files else files.reversed()) database.import(file)
                    // The card spent £25.11 on the €29 that PayPal received and paid out.
                    assertEquals(mapOf("Card GBP" to "-25.11", "Aurorabelova EUR" to "29"), database.balances(), "card first: $cardFirst")
                    assertEquals(1, database.exchangesOn("Card"))
                }
            }
        }

    @Test
    fun `the PayPal export and then a charge through Curve alone meet behind Curve`() =
        runTest {
            withInMemoryLedger { database ->
                database.curve()
                database.import(payPal(PAYPAL_FILE.take(2)))
                database.import(card(CARD_FILE.take(1)))
                assertEquals(mapOf("Card GBP" to "-21.92", "UBER PAYMENTS UK LIMITED GBP" to "21.92"), database.balances())
            }
        }

    @Test
    fun `a Monzo charge after the PayPal export meets its deposit`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(payPal(PAYPAL_FILE.subList(6, 8)))
                database.import(monzo())
                assertEquals(mapOf("Monzo GBP" to "-17.39", "Pret-a-Portrait Ltd GBP" to "17.39"), database.balances())
            }
        }

    @Test
    fun `card charges split in two meet one PayPal deposit in either order`() =
        runTest {
            for (cardFirst in listOf(true, false)) {
                withInMemoryLedger { database ->
                    database.curve()
                    val files = listOf(card(SPLIT_CARD_FILE), payPal(SPLIT_PAYPAL_FILE))
                    for (file in if (cardFirst) files else files.reversed()) database.import(file)
                    database.assertSplitPaymentsCountedOnce("card first: $cardFirst")
                }
            }
        }

    @Test
    fun `reading the card statement again after the PayPal export keeps the deposits of PayPal`() =
        runTest {
            withInMemoryLedger { database ->
                database.curve()
                database.import(payPal(PAYPAL_FILE))
                database.import(card(CARD_FILE))
                // A strategy change that moves every row's time by an hour, as a real change to a strategy would.
                database.import(card(CARD_FILE, strategy = LONDON_CARD))
                database.assertEachPaymentCountedOnce()
            }
        }

    @Test
    fun `reading split card charges again after the PayPal export counts each payment once`() =
        runTest {
            withInMemoryLedger { database ->
                database.curve()
                database.import(payPal(SPLIT_PAYPAL_FILE))
                database.import(card(SPLIT_CARD_FILE))
                database.import(card(SPLIT_CARD_FILE, strategy = LONDON_CARD))
                database.assertSplitPaymentsCountedOnce("read again")
            }
        }

    @Test
    fun `the older export leaves out what moved nothing and the echo of a withdrawal`() =
        runTest {
            withInMemoryLedger { database ->
                val legacy = payPal(LEGACY_FILE, columns = LEGACY_COLUMNS)
                database.import(legacy)
                // Money to and from a bank and a card names neither, so both wait on Unidentified: 11.95 out to the bank, and
                // 3.99 and 366 in from the card.
                assertEquals(
                    mapOf(
                        "Jason Tan GBP" to "-11.95",
                        "Google GBP" to "3.99",
                        "Dominik Pietrzyk GBP" to "366",
                        "$UNIDENTIFIED GBP" to "-358.04",
                    ),
                    database.balances(),
                )
            }
        }

    @Test
    fun `the balance column checks out per currency on the PayPal account`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(payPal(PAYPAL_FILE))
                val checks = database.checkBalances("PayPal")
                assertEquals(listOf("GBP", "USD"), checks.map { it.asset }.sorted())
                for (check in checks) {
                    // The card deposit, the conversion and the payment of one second end where PayPal says, whatever their order.
                    assertEquals(0, check.opening?.compareTo(BigDecimal("0")), "${check.asset} opening")
                    assertEquals(emptyList(), check.breaks, "${check.asset} breaks")
                }
            }
        }

    @Test
    fun `a fee the other side paid leaves the balance at the Total and charges them the fee as well`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(payPal(FEE_FILE))
                assertEquals(
                    mapOf(
                        // Received £5 of £5.50 sent, and sent $20 of which $19 arrived: PayPal kept the fee from the other side's money.
                        "PayPal GBP" to "5",
                        "PayPal USD" to "-20",
                        "PayPal Fees GBP" to "0.5",
                        "PayPal Fees USD" to "1",
                        "Sam Sender GBP" to "-5.5",
                        "Robin Receiver USD" to "19",
                    ),
                    database.balances(),
                )
                for (check in database.checkBalances("PayPal")) assertEquals(emptyList(), check.breaks, check.asset)
            }
        }

    @Test
    fun `a card charge through PayPal with no PayPal export pays the merchant once the pattern of PayPal is typed`() =
        runTest {
            withInMemoryLedger { database ->
                database.payPalTyped()
                database.import(amexStatement())
                assertEquals(AMEX_BALANCES, database.balances())
            }
        }

    @Test
    fun `reading the card statement again keeps the charge through PayPal`() =
        runTest {
            withInMemoryLedger { database ->
                database.payPalTyped()
                database.import(amexStatement())
                database.import(amexStatement())
                assertEquals(AMEX_BALANCES, database.balances())
            }
        }

    private suspend fun LedgerDatabase.assertEachPaymentCountedOnce() {
        assertEquals(
            mapOf(
                // The card paid for all three, once, and PayPal names the real payees and the currency it paid.
                "Card GBP" to "-42.45",
                "UBER PAYMENTS UK LIMITED GBP" to "21.92",
                "Uber Technologies, Inc USD" to "4.04",
                "Pret-a-Portrait Ltd GBP" to "17.39",
                // Money received and sent on to a bank that the export doesn't name.
                "Frank Frumento GBP" to "-8",
                "$UNIDENTIFIED GBP" to "8",
            ),
            balances(),
        )
        assertEquals(1, exchangesOn("PayPal"), "the conversion is a trade on PayPal")
    }

    private suspend fun LedgerDatabase.assertSplitPaymentsCountedOnce(message: String) {
        assertEquals(
            mapOf("Card GBP" to "-129.66", "Uber Technologies, Inc USD" to "28.08", "UBER PAYMENTS UK LIMITED GBP" to "107.81"),
            balances(),
            message,
        )
    }

    /** With no PayPal file, a person types how other statements write a payment through PayPal. */
    private suspend fun LedgerDatabase.payPalTyped() {
        val payPal = createEntity(EntityKind.ACCOUNT, "PayPal", AT.onTestDevice())
        addEntityFacts(payPal, listOf(TypedFact.Through("""(?i)^PAYPAL\s*\*\s*(.+?)(?:\s{2,}.*)?$""")), AT.onTestDevice())
    }

    private suspend fun LedgerDatabase.curve() {
        val curve = createEntity(EntityKind.ACCOUNT, "Curve", AT.onTestDevice())
        addEntityFacts(curve, listOf(TypedFact.Through("(?i)^(?:Refund: )?CRV\\*(.+)$")), AT.onTestDevice())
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

    /** The transactions with legs in two assets on [account]. */
    private suspend fun LedgerDatabase.exchangesOn(account: String): Int =
        testReads.ledgerReadsQueries
            .transactionsForAccount(account)
            .awaitAsList()
            .distinctBy { it.id }
            .count { transaction ->
                read.ledgerQueries
                    .transactionLegsWithAccounts(transaction.id)
                    .awaitAsList()
                    .map { it.asset }
                    .distinct()
                    .size == 2
            }

    private suspend fun payPal(
        rows: List<List<String>>,
        columns: List<String> = COLUMNS,
    ): FileBatch = read(PAYPAL_NAME, columns, rows, builtInStrategies)

    private suspend fun card(
        rows: List<List<String>>,
        strategy: String = CARD,
    ): FileBatch = read(CARD_NAME, CARD_COLUMNS, rows, listOf(StrategyJson.read(strategy)))

    /** A card statement whose charge through PayPal names the merchant after PayPal's way of writing it. */
    private suspend fun amexStatement(): FileBatch {
        val qif =
            """
            !Type:Bank
            D14/01/2020
            T-10.00
            PPAYPAL *GIFFGAFF 710795 000000000000
            M RETAIL GOODS Process Date 15/01/2020
            N99361810
            ^
            D19/01/2020
            T-16.10
            PSAINSBURY'S
            M GOODS Process Date 19/01/2020
            N99361811
            ^
            """.trimIndent()
        return assertIs<FileReading.Read>(readFile(SourceFile("amex.qif", qif.encodeToByteArray()), AT)).file
    }

    private suspend fun monzo(): FileBatch {
        val columns =
            listOf("Transaction ID", "Date", "Time", "Type", "Name", "Amount", "Currency", "Local amount", "Local currency", "Description")
        val row =
            listOf(
                "tx_paypal_1",
                "17/10/2025",
                "08:50:00",
                "Card payment",
                "PayPal",
                "-17.39",
                "GBP",
                "-17.39",
                "GBP",
                "PAYPAL *PRETPORTRAI",
            )
        val csv = (listOf(columns, row)).joinToString("\n") { it.joinToString(",") }
        val file = SourceFile("MonzoDataExport.csv", csv.encodeToByteArray(), AccountRecord(listOf(Fact("Monzo")), emptyList()))
        return assertIs<FileReading.Read>(readFile(file, AT)).file
    }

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
        const val PAYPAL_NAME = "2025-05-04-2026-05-03.CSV"
        const val CARD_NAME = "card_transactions_record_20251116_103317.csv"
        const val CARD_FUNDED_ROWS = 8

        val COLUMNS =
            listOf(
                "Date",
                "Time",
                "Time zone",
                "Name",
                "Type",
                "Status",
                "Currency",
                "Amount",
                "Fees",
                "Total",
                "Exchange Rate",
                "Receipt ID",
                "Balance",
                "Transaction ID",
                "Item Title",
            )
        val LEGACY_COLUMNS = listOf("Date", "Time", "Time zone", "Name", "Type", "Status", "Currency", "Amount", "Receipt ID", "Balance")
        val CARD_COLUMNS =
            listOf(
                "Timestamp (UTC)",
                "Transaction Description",
                "Currency",
                "Amount",
                "To Currency",
                "To Amount",
                "Native Currency",
                "Native Amount",
                "Native Amount (in USD)",
                "Transaction Kind",
                "Transaction Hash",
            )

        /** A card in pounds whose statement says where each payment went, and in what currency when that wasn't pounds. */
        val CARD =
            """
            {
              "name": "A card",
              "recognise": { "kind": "csv", "columns": ${CARD_COLUMNS.joinToString(",", "[", "]") { "\"$it\"" }} },
              "rules": [
                {
                  "name": "Charged in another currency",
                  "if": [{ "value": "{Currency}", "is": "{Native Currency}", "not": true }],
                  "then": { "lines": {
                    "own": { "exchanged": true },
                    "other": { "asset": { "currency": "{Currency}" }, "amount": "-{Amount}", "exchanged": true }
                  } }
                },
                {
                  "then": {
                    "time": { "read": "{Timestamp (UTC)}", "formats": ["yyyy-MM-dd HH:mm:ss"], "zone": "UTC" },
                    "description": "{Transaction Description}",
                    "lines": {
                      "own": { "is": "own", "account": { "name": "Card" }, "asset": { "currency": "{Native Currency}" }, "amount": "{Native Amount}" },
                      "other": { "is": "claimed", "account": { "name": "{Transaction Description}" }, "amount": "-{Native Amount}" }
                    }
                  }
                }
              ]
            }
            """

        // The card pays the merchant, and PayPal, which passed the money on, nets to nothing.
        val AMEX_BALANCES =
            mapOf("American Express GBP" to "-26.1", "SAINSBURY'S GBP" to "16.1", "GIFFGAFF 710795 000000000000 GBP" to "10")
        val LONDON_CARD = CARD.replace(""""zone": "UTC"""", """"zone": "Europe/London"""")

        fun cardRow(
            timestamp: String,
            description: String,
            nativeAmount: String,
            currency: String = "GBP",
            amount: String = nativeAmount,
        ) = listOf(timestamp, description, currency, amount, "", "", "GBP", nativeAmount, "0.0", "", "")

        @Suppress("LongParameterList")
        fun payPalRow(
            date: String,
            time: String,
            name: String,
            type: String,
            currency: String,
            amount: String,
            id: String,
            zone: String = "GMT",
            status: String = "Completed",
            balance: String = "0.00",
        ) = listOf(date, time, zone, name, type, status, currency, amount, "0.00", amount, "", "", balance, id, "")

        val FEE_FILE =
            listOf(
                listOf(
                    "01/03/2026",
                    "10:00:00",
                    "GMT",
                    "Sam Sender",
                    "General Payment",
                    "Completed",
                    "GBP",
                    "5.00",
                    "-0.50",
                    "5.00",
                    "",
                    "",
                    "5.00",
                    "F1",
                    "",
                ),
                listOf(
                    "02/03/2026",
                    "10:00:00",
                    "GMT",
                    "Robin Receiver",
                    "Mobile Payment",
                    "Completed",
                    "USD",
                    "-20.00",
                    "-1.00",
                    "-20.00",
                    "",
                    "",
                    "-20.00",
                    "F2",
                    "",
                ),
            )

        // PayPal books each payment minutes to an hour after the card.
        val CARD_FILE =
            listOf(
                cardRow("2025-11-02 11:02:33", "Crv*Paypal *Ubertrip 3", "-21.92"),
                cardRow("2025-10-20 20:15:04", "Crv*Paypal *Uber 40293", "-3.14"),
                cardRow("2025-10-17 08:57:28", "Paypal *Pretportrai", "-17.39"),
            )

        val PAYPAL_FILE =
            listOf(
                payPalRow(
                    "02/11/2025",
                    "11:55:15",
                    "UBER PAYMENTS UK LIMITED",
                    "Pre-approved Payment Bill User Payment",
                    "GBP",
                    "-21.92",
                    "1",
                    balance = "-21.92",
                ),
                payPalRow("02/11/2025", "11:55:15", "", "General Credit Card Deposit", "GBP", "21.92", "2"),
                payPalRow(
                    "20/10/2025",
                    "21:15:01",
                    "Uber Technologies, Inc",
                    "Pre-approved Payment Bill User Payment",
                    "USD",
                    "-4.04",
                    "3",
                    "BST",
                    balance = "-4.04",
                ),
                payPalRow("20/10/2025", "21:15:01", "", "General Credit Card Deposit", "GBP", "3.14", "4", "BST", balance = "3.14"),
                payPalRow("20/10/2025", "21:15:01", "", "General Currency Conversion", "GBP", "-3.14", "5", "BST"),
                payPalRow("20/10/2025", "21:15:01", "", "General Currency Conversion", "USD", "4.04", "6", "BST"),
                payPalRow(
                    "17/10/2025",
                    "09:57:32",
                    "Pret-a-Portrait Ltd",
                    "Express Checkout Payment",
                    "GBP",
                    "-17.39",
                    "7",
                    "BST",
                    balance = "-17.39",
                ),
                payPalRow("17/10/2025", "09:57:32", "", "General Credit Card Deposit", "GBP", "17.39", "8", "BST"),
                // Money received and sent on to the bank: no card involved, nothing to meet.
                payPalRow("10/10/2025", "07:34:03", "Frank Frumento", "Mobile Payment", "GBP", "8.00", "9", "BST", balance = "8.00"),
                payPalRow("10/10/2025", "08:32:34", "", "General Withdrawal", "GBP", "-8.00", "10", "BST", status = "Processing"),
            )

        // The card paid €29 for a £25.11 charge, and PayPal received the €29 the card sent.
        val FOREIGN_CARD_FILE = listOf(cardRow("2024-08-15 13:53:14", "Paypal *Jewelry", "-25.11", currency = "EUR", amount = "-29.0"))
        val FOREIGN_PAYPAL_FILE =
            listOf(
                payPalRow("14/08/2024", "22:48:31", "Aurorabelova", "General Payment", "EUR", "-29.00", "f1", "BST"),
                payPalRow("14/08/2024", "22:48:31", "", "General Credit Card Deposit", "EUR", "29.00", "f2", "BST"),
            )

        // Uber authorises one amount on the card and settles another through PayPal: £21.58 then a £0.27 top-up against
        // PayPal's £21.85 (paid on in dollars), and £107.84 less a £0.03 refund against £107.81.
        val SPLIT_CARD_FILE =
            listOf(
                cardRow("2025-10-20 19:14:56", "Crv*Paypal *Uber 40293", "-21.58"),
                cardRow("2025-10-21 10:02:38", "Crv*Paypal *Uber 40293", "-0.27"),
                cardRow("2025-04-08 21:32:48", "Crv*Paypal *Uber 40293", "-107.84"),
                cardRow("2025-04-08 21:40:54", "Refund: Crv*Paypal *Uber 40293", "0.03"),
            )
        val SPLIT_PAYPAL_FILE =
            listOf(
                payPalRow(
                    "20/10/2025",
                    "20:53:44",
                    "Uber Technologies, Inc",
                    "Pre-approved Payment Bill User Payment",
                    "USD",
                    "-28.08",
                    "s1",
                    "BST",
                ),
                payPalRow("20/10/2025", "20:53:44", "", "General Credit Card Deposit", "GBP", "21.85", "s2", "BST"),
                payPalRow("20/10/2025", "20:53:44", "", "General Currency Conversion", "GBP", "-21.85", "s3", "BST"),
                payPalRow("20/10/2025", "20:53:44", "", "General Currency Conversion", "USD", "28.08", "s4", "BST"),
                payPalRow(
                    "08/04/2025",
                    "22:39:52",
                    "UBER PAYMENTS UK LIMITED",
                    "Pre-approved Payment Bill User Payment",
                    "GBP",
                    "-107.81",
                    "s5",
                    "BST",
                ),
                payPalRow("08/04/2025", "22:39:52", "", "General Credit Card Deposit", "GBP", "107.81", "s6", "BST"),
            )

        fun legacyRow(
            time: String,
            name: String,
            type: String,
            status: String,
            amount: String,
        ) = listOf("11/05/2019", time, "BST", name, type, status, "GBP", amount, "", "0.00")

        val LEGACY_FILE =
            listOf(
                legacyRow("10:37:09", "Jason Tan", "Mobile Payment", "Completed", "11.95"),
                // The withdrawal that moved the balance, then its echo two seconds later.
                legacyRow("11:23:28", "", "General Withdrawal", "Removed", "-11.95"),
                legacyRow("11:23:30", "", "General Withdrawal", "Completed", "-11.95"),
                // An authorisation and its completed twin bracket the real payment.
                legacyRow("12:00:00", "Google", "General Authorisation", "Pending", "-3.99"),
                legacyRow("12:00:04", "", "General Credit Card Deposit", "Completed", "3.99"),
                legacyRow("12:00:04", "Google", "Pre-approved Payment Bill User Payment", "Completed", "-3.99"),
                legacyRow("12:00:04", "Google", "General Authorisation", "Completed", "-3.99"),
                legacyRow("13:00:00", "", "General Credit Card Deposit", "Refused", "19.74"),
                // A request for money, paid by the rows that follow it; it moves nothing itself.
                legacyRow("14:00:00", "Dominik Pietrzyk", "Request Received", "Completed", "366.00"),
                legacyRow("14:04:49", "Dominik Pietrzyk", "General Payment", "Completed", "-366.00"),
                legacyRow("14:04:49", "", "General Credit Card Deposit", "Completed", "366.00"),
            )
    }
}
