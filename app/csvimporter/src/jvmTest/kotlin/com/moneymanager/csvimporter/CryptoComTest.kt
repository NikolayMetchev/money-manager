package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/**
 * Crypto.com's three app exports, which share their columns, through the built-in Crypto.com strategies: the card's statement,
 * the cash wallet's and the crypto wallet's. Each is known by its file name, or the card and cash files by their kinds. The cash
 * export's kind says which way money moved, not the sign, and a conversion between cash and a coin is in both the cash and the
 * crypto export, as one exchange.
 */
class CryptoComTest {
    @Test
    fun `each export selects its strategy by its file name and a renamed card or cash file by its kinds`() =
        runTest {
            assertEquals("Crypto.com Card CSV", export(CARD_NAME, SPOTIFY).batch.reading.strategy)
            assertEquals("Crypto.com Cash CSV", export(CASH_NAME, TOP_UP).batch.reading.strategy)
            assertEquals("Crypto.com Crypto CSV", export(CRYPTO_NAME, CASHBACK, PURCHASE_IN_CRYPTO).batch.reading.strategy)
            assertEquals("Crypto.com Card CSV", export("renamed.csv", SPOTIFY).batch.reading.strategy)
            assertEquals("Crypto.com Cash CSV", export("renamed.csv", TOP_UP).batch.reading.strategy)
            assertEquals("Crypto.com Cash CSV", export(NEW_CASH_NAME, TOP_UP).batch.reading.strategy)
        }

    @Test
    fun `an empty cash export is recognized by its original filename and header`() =
        runTest {
            val file = export(CASH_NAME)
            assertEquals("Crypto.com Cash CSV", file.batch.reading.strategy)
            assertEquals(emptyList(), file.batch.records)
        }

    @Test
    fun `an older export without the transaction hash is read the same`() =
        runTest {
            val columns = COLUMNS.dropLast(1)
            assertEquals("Crypto.com Cash CSV", export(CASH_NAME, TOP_UP.dropLast(1), columns = columns).batch.reading.strategy)
            assertEquals("Crypto.com Card CSV", export(CARD_NAME, SPOTIFY.dropLast(1), columns = columns).batch.reading.strategy)
        }

    @Test
    fun `a bank deposit and withdrawal leave the bank unnamed`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CASH_NAME, DEPOSIT, WITHDRAWAL))
                assertEquals(mapOf("$CASH GBP" to "-3055.89", "$UNIDENTIFIED GBP" to "3055.89"), database.balances())
            }
        }

    @Test
    fun `a top-up of the card leaves the cash though its amount is positive`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CASH_NAME, TOP_UP))
                assertEquals(mapOf("$CASH GBP" to "-400", "$CARD GBP" to "400"), database.balances())
            }
        }

    @Test
    fun `a purchase exchanges cash for a coin in the Crypto_com account`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CASH_NAME, PURCHASE))
                assertEquals(mapOf("$CASH GBP" to "-5000", "$WALLET TGBP" to "5000"), database.balances())
                assertEquals(1, database.exchanges())
            }
        }

    @Test
    fun `a sale exchanges a coin in the Crypto_com account for cash`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CASH_NAME, SALE))
                assertEquals(mapOf("$CASH GBP" to "5009.86", "$WALLET TGBP" to "-5009.86"), database.balances())
                assertEquals(1, database.exchanges())
            }
        }

    @Test
    fun `a purchase of bitcoin with cash is an exchange`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(export(CASH_NAME, row("2023-11-20 09:00:00", "GBP -> BTC", "GBP", "100.0", "BTC", "0.005", "viban_purchase")))
                assertEquals(mapOf("$CASH GBP" to "-100", "$WALLET BTC" to "0.005"), database.balances())
            }
        }

    @Test
    fun `a cash row keeps its kind`() =
        runTest {
            assertEquals(
                "viban_card_top_up",
                export(CASH_NAME, TOP_UP)
                    .batch.records
                    .single()
                    .attributes["Crypto.com kind"],
            )
        }

    @Test
    fun `a card payment is to the merchant the description names`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CARD_NAME, SPOTIFY))
                assertEquals(mapOf("$CARD GBP" to "-12.99", "Spotify P3 C6 Ef4945 GBP" to "12.99"), database.balances())
            }
        }

    @Test
    fun `a card payment in another currency pays the merchant in it and the card exchanges its own`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CARD_NAME, card("2023-11-20 10:00:00", "Of", "USD", "-3.97", "-3.03")))
                assertEquals(mapOf("$CARD GBP" to "-3.03", "Of USD" to "3.97"), database.balances())
                assertEquals(1, database.exchanges(CARD))
            }
        }

    @Test
    fun `a refund in another currency is exchanged into what the card received`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CARD_NAME, card("2023-11-20 10:00:00", "Refund: Of", "USD", "3.97", "3.03")))
                assertEquals(mapOf("$CARD GBP" to "3.03", "Refund: Of USD" to "-3.97"), database.balances())
            }
        }

    @Test
    fun `a card payment in a currency no asset has pays the merchant in that code`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CARD_NAME, card("2023-11-20 10:00:00", "Somewhere", "XYZ", "-3.97", "-3.03")))
                assertEquals(mapOf("$CARD GBP" to "-3.03", "Somewhere XYZ" to "3.97"), database.balances())
            }
        }

    @Test
    fun `a card payment in the currency of the card is no exchange`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CARD_NAME, card("2023-11-20 10:00:00", "Tesco", "GBP", "-3.03", "-3.03")))
                assertEquals(0, database.exchanges(CARD))
            }
        }

    @Test
    fun `a top-up of the card says only that money arrived in either wording`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(
                        export(
                            CARD_NAME,
                            CARD_TOP_UP,
                            card("2021-06-01 10:00:00", "GBP -> GBP", "GBP", "1500.0", "1500.0", "GBP", "1500.0"),
                        ),
                    )
                assertEquals(mapOf("$CARD GBP" to "1900", "$UNIDENTIFIED GBP" to "-1900"), database.balances())
            }
        }

    @Test
    fun `a top-up paid from another coin names the conversion that paid it`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CARD_NAME, card("2021-06-01 10:00:00", "TGBP -> GBP", "GBP", "4000.0", "4000.0", "TGBP", "4000.0")))
                assertEquals(mapOf("$CARD GBP" to "4000", "TGBP -> GBP GBP" to "-4000"), database.balances())
            }
        }

    @Test
    fun `a later card export that dates a purchase when it was charged lists it once`() =
        runTest {
            withInMemoryLedger { database ->
                val bus = card("2024-02-20 08:00:00", "Bus", "GBP", "-1.75", "-1.75")
                val train = card("2024-03-10 08:00:00", "Train", "GBP", "-9.5", "-9.5")
                val used = card("2024-02-23 20:00:00", "Hotel", "GBP", "-120.5", "-120.5")
                val charged = card("2024-02-26 09:00:00", "Hotel", "GBP", "-120.5", "-120.5")
                val soon = export(CARD_NAME, train, used, bus)
                val later = export("card_transactions_record_20240701_120000.csv", train, charged, bus)
                assertEquals(RequestStatus.SAVED, database.applyRequest(ImportRequest(listOf(soon, later), AT.onTestDevice())).status)
                assertEquals("-131.75", database.balances()["$CARD GBP"])
            }
        }

    @Test
    fun `an exchange of one coin for another stays in the Crypto_com account`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(
                        export(
                            CRYPTO_NAME,
                            row("2023-11-19 20:04:29", "TGBP -> CRO", "TGBP", "-1499.936259", "CRO", "4965.5", "crypto_exchange"),
                        ),
                    )
                assertEquals(mapOf("$WALLET TGBP" to "-1499.936259", "$WALLET CRO" to "4965.5"), database.balances())
                assertEquals(1, database.exchanges())
            }
        }

    @Test
    fun `the purchase and sale with cash in the crypto export are the same exchanges as in the cash export`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CRYPTO_NAME, PURCHASE_IN_CRYPTO, SALE_IN_CRYPTO))
                assertEquals(
                    mapOf("$CASH GBP" to "-4953.97", "$WALLET TGBP" to "4953.97"),
                    database.balances(),
                )
                database
                    .import(
                        export(
                            CASH_NAME,
                            PURCHASE,
                            row("2023-11-21 10:00:00", "TGBP -> GBP", "TGBP", "46.03", "GBP", "46.03", "crypto_viban"),
                        ),
                    )
                assertEquals(
                    mapOf("$CASH GBP" to "-4953.97", "$WALLET TGBP" to "4953.97"),
                    database.balances(),
                    "each exchange counts once",
                )
            }
        }

    @Test
    fun `a payment in its own coin is to whoever the description names`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(
                        export(
                            CRYPTO_NAME,
                            row("2023-11-19 20:04:29", "Crypto payment", "CRO", "-100.0", "CRO", "-100.0", "crypto_payment"),
                        ),
                    )
                assertEquals(mapOf("$WALLET CRO" to "-100", "Crypto payment CRO" to "100"), database.balances())
                assertEquals(0, database.exchanges())
            }
        }

    @Test
    fun `cashback comes from whoever the description names`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CRYPTO_NAME, CASHBACK))
                assertEquals(mapOf("$WALLET CRO" to "0.37", "Card Cashback CRO" to "-0.37"), database.balances())
            }
        }

    @Test
    fun `money between the app and the exchange is with Crypto_com Exchange`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    export(
                        CRYPTO_NAME,
                        row(
                            "2023-11-19 20:04:29",
                            "Withdraw to Exchange from App wallet",
                            "CRO",
                            "-500.0",
                            "",
                            "",
                            "crypto_to_exchange_transfer",
                        ),
                    ),
                )
                assertEquals(mapOf("$WALLET CRO" to "-500", "Crypto.com Exchange CRO" to "500"), database.balances())
            }
        }

    @Test
    fun `small balances converted together are one exchange`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    export(
                        CRYPTO_NAME,
                        row("2023-11-19 20:04:29", "Convert Dust", "SHIB", "-1000", "", "", "dust_conversion_debited"),
                        row("2023-11-19 20:04:30", "Convert Dust", "DOGE", "-2", "", "", "dust_conversion_debited"),
                        row("2023-11-19 20:04:31", "Convert Dust", "CRO", "0.53", "", "", "dust_conversion_credited"),
                        row("2023-11-20 08:00:00", "Card Cashback", "CRO", "0.1", "", "", "referral_card_cashback"),
                    ),
                )
                assertEquals(
                    mapOf("$WALLET SHIB" to "-1000", "$WALLET DOGE" to "-2", "$WALLET CRO" to "0.63", "Card Cashback CRO" to "-0.1"),
                    database.balances(),
                )
                assertEquals(1, database.exchanges())
            }
        }

    @Test
    fun `a lockup given twice under two names in one second moves the coins once`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    export(
                        CRYPTO_NAME,
                        row("2021-06-16 07:28:09", "CRO Lockup", "CRO", "-3465.0", "", "", "lockup_lock"),
                        row("2021-06-16 07:28:09", "CRO Stake", "CRO", "-3465.0", "", "", "lockup_lock"),
                        row("2021-07-16 02:00:00", "CRO Lockup Rewards", "CRO", "12.5", "", "", "mco_stake_reward"),
                        row("2021-07-16 02:00:00", "CRO Stake Rewards", "CRO", "12.5", "", "", "mco_stake_reward"),
                    ),
                )
                assertEquals("-3452.5", database.balances().getValue("$WALLET CRO"))
            }
        }

    @Test
    fun `all three exports together count the card top-up once from the cash`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    export(CARD_NAME, CARD_TOP_UP, SPOTIFY),
                    export(CASH_NAME, DEPOSIT, TOP_UP, PURCHASE, SALE, WITHDRAWAL),
                    export(
                        CRYPTO_NAME,
                        CASHBACK,
                        row("2023-11-19 10:00:00", "Card Cashback", "CRO", "0.42", "", "", "referral_card_cashback"),
                    ),
                )
                assertEquals(EVERYTHING, database.balances())
                assertEquals(2, database.recordsOf(CARD, "400"), "both exports' records of the top-up are one transaction")
            }
        }

    @Test
    fun `the cash export and then the card statement reach the same result`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CASH_NAME, DEPOSIT, TOP_UP, PURCHASE, SALE, WITHDRAWAL))
                database
                    .import(
                        export(
                            CRYPTO_NAME,
                            CASHBACK,
                            row("2023-11-19 10:00:00", "Card Cashback", "CRO", "0.42", "", "", "referral_card_cashback"),
                        ),
                    )
                database.import(export(CARD_NAME, CARD_TOP_UP, SPOTIFY))
                assertEquals(EVERYTHING, database.balances())
            }
        }

    @Test
    fun `one purchase worded differently by two exports is booked once`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CASH_NAME, PURCHASE))
                database
                    .import(
                        export(
                            NEW_CASH_NAME,
                            row("2023-11-20 09:00:00", "Bought TGBP", "GBP", "5000.0", "TGBP", "5000.0", "viban_purchase"),
                        ),
                    )
                assertEquals(mapOf("$CASH GBP" to "-5000", "$WALLET TGBP" to "5000"), database.balances())
            }
        }

    @Test
    fun `the record of a deposit by the bank names where the one by the cash export came from in either order`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CASH_NAME, DEPOSIT, TOP_UP, PURCHASE, SALE, WITHDRAWAL))
                database.import(bank())
                assertEquals(WITH_BANK, database.balances())
                assertEquals(2, database.recordsOf(CASH, "2000"))
            }
            withInMemoryLedger { database ->
                database.import(bank())
                database.import(export(CASH_NAME, DEPOSIT, TOP_UP, PURCHASE, SALE, WITHDRAWAL))
                assertEquals(WITH_BANK, database.balances())
            }
        }

    @Test
    fun `a person saying the two records of the deposit are different makes both count`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(bank())
                database.import(export(CASH_NAME, DEPOSIT))
                val [bank, cash] = database.depositRecords()
                database.decide(RequestDecision.SameEvent(cash, bank, same = false))
                assertEquals(
                    mapOf("Bank GBP" to "-2000", "$CASH GBP" to "4000", "$UNIDENTIFIED GBP" to "-2000"),
                    database.balances(),
                )
            }
        }

    @Test
    fun `the same rows in exports of other names repeat nothing`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(CARD_NAME, CARD_TOP_UP, SPOTIFY), export(CASH_NAME, DEPOSIT, TOP_UP, PURCHASE, SALE, WITHDRAWAL))
                val before = database.balances()
                database.import(
                    export("card_transactions_record_20240101_000000.csv", CARD_TOP_UP, SPOTIFY),
                    export("fiat_transactions_record_20240101_000000.csv", DEPOSIT, TOP_UP, PURCHASE, SALE, WITHDRAWAL),
                )
                assertEquals(before, database.balances())
            }
        }

    @Test
    fun `an export with no rows imports nothing`() =
        runTest {
            val read = readFile(SourceFile("renamed.csv", COLUMNS.joinToString(",").encodeToByteArray()), AT)
            assertIs<FileReading.NotRecognised>(read, "a heading alone can't say whose export it is: $read")
        }

    private suspend fun LedgerDatabase.import(vararg files: FileBatch) {
        val result = applyRequest(ImportRequest(files.toList(), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    private suspend fun LedgerDatabase.decide(decision: RequestDecision): ImportReport {
        val result = applyRequest(ImportRequest(emptyList(), AT.onTestDevice(), decisions = listOf(decision)))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
        return result
    }

    /** Every counted balance that isn't zero, by account and asset: `"Crypto.com Cash GBP"`. */
    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    /** The transactions with legs in two assets or more on [account]. */
    private suspend fun LedgerDatabase.exchanges(account: String = WALLET): Int =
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
                    .size >= 2
            }

    /** How many records the one transaction on [account] moving [amount] has. */
    private suspend fun LedgerDatabase.recordsOf(
        account: String,
        amount: String,
    ): Int {
        val transaction =
            testReads.ledgerReadsQueries
                .transactionsForAccount(account)
                .awaitAsList()
                .distinctBy { it.id }
                .single { transaction ->
                    read.ledgerQueries
                        .transactionLegsWithAccounts(transaction.id)
                        .awaitAsList()
                        .any { it.account == account && it.amount.toBigDecimal().compareTo(amount.toBigDecimal()) == 0 }
                }
        return read.ledgerQueries
            .transactionRecords(transaction.id)
            .awaitAsList()
            .size
    }

    /** The bank's record of the deposit, then the cash export's. */
    private suspend fun LedgerDatabase.depositRecords(): List<Long> =
        read.reportQueries
            .reportRecords()
            .awaitAsList()
            .filter { it.description == "Deposit" || it.description == "GBP Deposit (via FPS)" }
            .map { it.id }

    private suspend fun export(
        name: String,
        vararg rows: List<String>,
        columns: List<String> = COLUMNS,
    ): FileBatch {
        val csv = (listOf(columns) + rows).joinToString("\n") { row -> row.joinToString(",") }
        return assertIs<FileReading.Read>(readFile(SourceFile(name, csv.encodeToByteArray()), AT)).file
    }

    /** A bank's record of the deposit, nine hours before Crypto.com's, naming the cash wallet. */
    private suspend fun bank(): FileBatch {
        val csv = "Date,Description,Amount\n2023-11-17 02:18:14,Deposit,-2000.00"
        val read = readFile(SourceFile("bank.csv", csv.encodeToByteArray()), AT, listOf(StrategyJson.read(BANK)))
        return assertIs<FileReading.Read>(read, "$read").file
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-12-20T00:00:00Z")
        const val UNIDENTIFIED = "Unidentified"
        const val CARD = "Crypto.com Card"
        const val CASH = "Crypto.com Cash"
        const val WALLET = "Crypto.com"
        const val CARD_NAME = "card_transactions_record_20231120_210200.csv"
        const val CASH_NAME = "fiat_transactions_record_20231120_085814.csv"
        const val NEW_CASH_NAME = "cash_transactions_record_20260707_184457.csv"
        const val CRYPTO_NAME = "crypto_transactions_record_20231119_121744.csv"
        val COLUMNS =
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

        @Suppress("LongParameterList")
        fun row(
            time: String,
            description: String,
            currency: String,
            amount: String,
            to: String,
            toAmount: String,
            kind: String,
        ): List<String> = listOf(time, description, currency, amount, to, toAmount, "GBP", amount, "0.0", kind, "")

        @Suppress("LongParameterList")
        fun card(
            time: String,
            description: String,
            currency: String,
            amount: String,
            native: String,
            to: String = "",
            toAmount: String = "",
        ): List<String> = listOf(time, description, currency, amount, to, toAmount, "GBP", native, "0.0", "", "")

        val DEPOSIT = row("2023-11-17 11:18:14", "GBP Deposit (via FPS)", "GBP", "2000.0", "GBP", "2000.0", "viban_deposit")
        val TOP_UP = row("2023-11-19 20:03:12", "Top Up Card", "GBP", "400.0", "GBP", "400.0", "viban_card_top_up")
        val PURCHASE = row("2023-11-20 09:00:00", "GBP -> TGBP", "GBP", "5000.0", "TGBP", "5000.0", "viban_purchase")
        val SALE = row("2023-11-21 10:00:00", "TGBP -> GBP", "TGBP", "5009.86", "GBP", "5009.86", "crypto_viban")
        val WITHDRAWAL = row("2023-11-22 11:00:00", "GBP Withdrawal (via FPS)", "GBP", "-5055.89", "GBP", "-5055.89", "viban_withdrawal")
        val CARD_TOP_UP: List<String> = card("2023-11-19 20:04:29", "GBP Deposit", "GBP", "400.0", "400.0")
        val SPOTIFY: List<String> = card("2023-11-19 21:15:00", "Spotify P3 C6 Ef4945", "GBP", "-12.99", "-12.99")
        val CASHBACK = row("2023-11-19 08:00:00", "Card Cashback", "CRO", "0.37", "", "", "referral_card_cashback")
        val PURCHASE_IN_CRYPTO = row("2023-11-20 09:00:00", "GBP -> TGBP", "GBP", "-5000.0", "TGBP", "5000.0", "viban_purchase")
        val SALE_IN_CRYPTO = row("2023-11-21 10:00:00", "TGBP -> GBP", "TGBP", "-46.03", "GBP", "46.03", "crypto_viban_exchange")
        val EVERYTHING =
            mapOf(
                "$CASH GBP" to "-3446.03",
                "$CARD GBP" to "387.01",
                "Spotify P3 C6 Ef4945 GBP" to "12.99",
                "$WALLET TGBP" to "-9.86",
                "$WALLET CRO" to "0.79",
                "Card Cashback CRO" to "-0.79",
                "$UNIDENTIFIED GBP" to "3055.89",
            )
        val WITH_BANK =
            mapOf(
                "$CASH GBP" to "-3446.03",
                "$CARD GBP" to "400",
                "$WALLET TGBP" to "-9.86",
                "Bank GBP" to "-2000",
                "$UNIDENTIFIED GBP" to "5055.89",
            )

        /** A bank whose statement names the account it paid. */
        const val BANK =
            """
            {
              "name": "A bank",
              "recognise": { "kind": "csv", "columns": ["Date", "Description", "Amount"] },
              "rules": [
                {
                  "then": {
                    "time": { "read": "{Date}", "formats": ["yyyy-MM-dd HH:mm:ss"], "zone": "UTC" },
                    "description": "{Description}",
                    "lines": {
                      "own": { "is": "own", "account": { "name": "Bank" }, "asset": { "currency": "GBP" }, "amount": "{Amount}" },
                      "other": { "is": "claimed", "account": { "name": "Crypto.com Cash" } }
                    }
                  }
                }
              ]
            }
            """
    }
}
