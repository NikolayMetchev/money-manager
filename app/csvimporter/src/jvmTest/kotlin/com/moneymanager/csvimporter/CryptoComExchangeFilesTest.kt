package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.openGaps
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** The exports of Crypto.com's exchange: trade history, order history and transactions. */
class CryptoComExchangeFilesTest {
    @Test
    fun `each export is known by its columns below the disclaimer`() =
        runTest {
            val expected =
                mapOf(
                    trades(SALE) to "Crypto.com Exchange Trade History CSV",
                    orders("7,2026-01-02 10:00:00.000,CRO_BTC,LIMIT,SELL,1000,0.0000007123,1000,0.0007123000,0.0000000000,FILLED") to
                        "Crypto.com Exchange Order History CSV",
                    transactions(SALE_ROWS) to "Crypto.com Exchange Transactions CSV",
                )
            for ([csv, strategy] in expected) {
                val read = assertIs<FileReading.Read>(readFile(SourceFile("export.csv", csv.encodeToByteArray()), NOW, builtInStrategies))
                assertEquals(strategy, read.file.batch.reading.strategy)
            }
        }

    @Test
    fun `a trade in both exports is one trade and what it gave is exact whichever is newer`() =
        runTest {
            val orders =
                mapOf(
                    listOf(trades(SALE), transactions(SALE_ROWS)) to "0.00000172733925",
                    listOf(transactions(SALE_ROWS), trades(SALE)) to "0.00000173",
                )
            for ([order, fee] in orders) {
                withInMemoryLedger { database ->
                    order.forEachIndexed { index, csv -> database.import(csv, NOW + index.hours) }
                    assertEquals(
                        mapOf(
                            "$EXCHANGE CRO" to "-1000",
                            "$EXCHANGE BTC" to "0.00071057266075",
                            // The fee is as the newest says it, and only the trade history rounds it.
                            "$EXCHANGE Fees BTC" to fee,
                        ),
                        database.balances(),
                    )
                    assertEquals(emptyList(), database.integrityProblems())
                }
            }
        }

    @Test
    fun `a fee in the dollars of the exchange comes off the dollars of the pair`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    trades("7,8,2026-01-02 10:00:00.000,CRO_USD,SELL,0.14784,419,61.94496,0.30972480,USD_Stable_Coin"),
                )
                val expected =
                    mapOf("$EXCHANGE CRO" to "-419", "$EXCHANGE USD" to "61.6352352", "$EXCHANGE Fees USD" to "0.3097248")
                assertEquals(expected, database.balances())
                database.import(
                    transactions(
                        "1,2026-01-02 10:00:00.000,2026-01-02,TRADING,USD_Stable_Coin,,BUY,61.94496,61.94496,0,7,8,9,c",
                        "2,2026-01-02 10:00:00.000,2026-01-02,TRADING,CRO,,SELL,-419,-419,0,7,8,9,c",
                        "3,2026-01-02 10:00:00.000,2026-01-02,TRADE_FEE,USD_Stable_Coin,,NULL_VAL,-0.3097248,-0.3097248,0,7,8,9,c",
                    ),
                )
                assertEquals(expected, database.balances())
            }
        }

    @Test
    fun `small balances swept into CRO are one exchange whose fee is paid in CRO`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    transactions(
                        "1,2026-01-02 10:00:00.834,2026-01-02,CRYPTO_DUSTING,CRO,,NULL_VAL,-0.004,-0.004,0,0,0,0,",
                        "2,2026-01-02 10:00:00.834,2026-01-02,CRYPTO_DUSTING,CRO,,NULL_VAL,0.97,0.97,0,0,0,0,",
                        "3,2026-01-02 10:00:00.834,2026-01-02,CRYPTO_DUSTING,BTC,,NULL_VAL,-0.000001,-0.000001,0,0,0,0,",
                    ),
                )
                assertEquals(
                    mapOf("$EXCHANGE CRO" to "0.966", "$EXCHANGE BTC" to "-0.000001", "$EXCHANGE Fees CRO" to "0.004"),
                    database.balances(),
                )
            }
        }

    @Test
    fun `staked coins are in an account of their own with their rewards and come back less the fee`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    transactions(
                        "1,2026-01-02 10:00:00.000,2026-01-02,STAKING,SUI,,NULL_VAL,-10,-10,0,0,0,0,stake",
                        "2,2026-01-02 10:00:00.000,2026-01-02,STAKING,SUI.staked,,NULL_VAL,10,10,0,0,0,0,stake",
                        "3,2026-01-03 10:00:00.000,2026-01-03,STAKING_REWARDS,SUI.staked,,NULL_VAL,0.5,0.5,0,0,0,0,reward",
                        "4,2026-01-03 11:00:00.000,2026-01-03,SOFT_STAKE_REWARD,BTC,,NULL_VAL,0.0001,0.0001,0,0,0,0,soft",
                        "5,2026-01-04 10:00:00.000,2026-01-04,UNSTAKING,SUI,,NULL_VAL,10.5,10.5,0,0,0,0,back",
                        "6,2026-01-04 10:00:00.000,2026-01-04,UNSTAKING,SUI.staked,,NULL_VAL,-10.5,-10.5,0,0,0,0,back",
                        "7,2026-01-04 10:00:02.000,2026-01-04,FEES,SUI,,NULL_VAL,-0.2,-0.2,0,0,0,0,back",
                    ),
                )
                assertEquals(
                    mapOf(
                        "$EXCHANGE SUI" to "0.3",
                        "$EXCHANGE BTC" to "0.0001",
                        "$EXCHANGE Fees SUI" to "0.2",
                        "$EXCHANGE Staking Rewards SUI" to "-0.5",
                        "$EXCHANGE Staking Rewards BTC" to "-0.0001",
                    ),
                    database.balances(),
                )
            }
        }

    @Test
    fun `money from and to the app is with the app and a withdrawal to a blockchain asks for its fee`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    transactions(
                        "1,2026-01-02 10:00:00.000,2026-01-02,OFFCHAIN_DEPOSIT,CRO,,NULL_VAL,100,100,0,0,0,0,in",
                        "2,2026-01-03 10:00:00.000,2026-01-03,OFFCHAIN_WITHDRAWAL,CRO,,NULL_VAL,-30,-30,0,0,0,0,out",
                        "3,2026-01-04 10:00:00.000,2026-01-04,ONCHAIN_WITHDRAWAL,CRO,,NULL_VAL,-20,-20,0,0,0,0,chain",
                    ),
                )
                assertEquals(
                    mapOf("$EXCHANGE CRO" to "50", "Crypto.com CRO" to "-70", "Unidentified CRO" to "20"),
                    database.balances(),
                )
                assertEquals(listOf("Withdrawal fee"), database.openGaps().map { it.name })
            }
        }

    @Test
    fun `exports that overlap list nothing twice`() =
        runTest {
            val reward = "4,2026-01-03 11:00:00.000,2026-01-03,SOFT_STAKE_REWARD,BTC,,NULL_VAL,0.0001,0.0001,0,0,0,0,soft"
            val another = "5,2026-01-03 11:00:00.000,2026-01-03,SOFT_STAKE_REWARD,BTC,,NULL_VAL,0.0001,0.0001,0,0,0,0,soft 2"
            withInMemoryLedger { database ->
                database.import(transactions(SALE_ROWS, reward))
                database.import(transactions(SALE_ROWS, reward, another), NOW + 1.hours)
                assertEquals("-0.0002", database.balances()["$EXCHANGE Staking Rewards BTC"])
                assertEquals("-1000", database.balances()["$EXCHANGE CRO"])
            }
        }

    @Test
    fun `an order is joined with its trade`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    orders(
                        "7,2026-01-02 10:00:00.000,CRO_BTC,LIMIT,SELL,1000,0.0000007123,1000,0.0007123000,0.0000000000,FILLED",
                        "9,2026-01-02 11:00:00.000,CRO_BTC,LIMIT,SELL,1000,0.0000000000,0,0.0000000000,0.0000000000,CANCELED",
                    ),
                )
                database.import(trades(SALE))
                val states = listOf("7" to "FILLED", "9" to "CANCELLED")
                for ([number, state] in states) {
                    val order =
                        database.read.ordersQueries
                            .orderByNumber("Crypto.com order number", number)
                            .awaitAsOne()
                    assertEquals(
                        state,
                        database.testReads.sourceReadsQueries
                            .currentOrder(order)
                            .awaitAsOne()
                            .state,
                    )
                    assertEquals(
                        if (number == "7") 1 else 0,
                        database.testReads.sourceReadsQueries
                            .fillsForOrder(order)
                            .awaitAsList()
                            .size,
                    )
                }
            }
        }

    private suspend fun LedgerDatabase.import(
        csv: String,
        producedAt: Instant = NOW,
    ) {
        val read = assertIs<FileReading.Read>(readFile(SourceFile("export.csv", csv.encodeToByteArray()), producedAt))
        assertEquals(emptyList(), read.file.batch.unread)
        val result = applyRequest(ImportRequest(listOf(read.file), producedAt.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-19T00:00:00Z")
        const val EXCHANGE = "Crypto.com Exchange"

        /** The fee is 0.00000172733925, and what the sale gave before it ends in a zero, so that the two don't round alike. */
        const val SALE = "7,8,2026-01-02 10:00:00.000,CRO_BTC,SELL,0.0000007123,1000,0.0007123000,0.00000173,BTC"
        val SALE_ROWS =
            listOf(
                "1,2026-01-02 10:00:00.000,2026-01-02,TRADING,BTC,,BUY,0.0007123,0.0007123,0,7,8,9,c",
                "2,2026-01-02 10:00:00.000,2026-01-02,TRADING,CRO,,SELL,-1000,-1000,0,7,8,9,c",
                "3,2026-01-02 10:00:00.000,2026-01-02,TRADE_FEE,BTC,,NULL_VAL,-0.00000172733925,-0.00000172733925,0,7,8,9,c",
            ).joinToString("\n")

        fun export(
            heading: String,
            rows: Array<out String>,
        ) = """
            |"You understand and agree that the content of this document reflects order(s) placed."
            |"Export contains maximum 65,000 data, older data after the limit will be excluded."
            |Export Date: 2026-12-19T00:00:00.000000Z[UTC]
            |$heading
            |
            """.trimMargin() + rows.joinToString("\n")

        fun trades(vararg rows: String) =
            export(
                "Order ID,Trade ID,Time (UTC),Symbol,Side,Trade Price,Trade Amount,Volume of Business,Fee,Fee Currency",
                rows,
            )

        fun orders(vararg rows: String) =
            export(
                "Order ID,Time (UTC),Pair,Order Type,Side,Order Amount,Average Price,Deal Volume,Total,Trigger Condition,Status",
                rows,
            )

        fun transactions(vararg rows: String) =
            export(
                "Journal ID,Time (UTC),Event Date,Journal Type,Instrument,Taker Side,Side,Transaction Quantity,Transaction Cost," +
                    "Realized PNL,Order ID,Trade ID,Trade Match ID,Client Order Id",
                rows,
            )
    }
}
