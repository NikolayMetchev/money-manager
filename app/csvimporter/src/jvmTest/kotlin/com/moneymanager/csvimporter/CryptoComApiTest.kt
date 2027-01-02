package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.Download
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.read
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.registerConnection
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Crypto.com's exchange, through the built-in Crypto.com Exchange strategy: signed JSON requests for trades, orders and deposits. */
class CryptoComApiTest {
    private val strategy = builtInStrategies.single { it.name == "Crypto.com Exchange" }

    @Test
    fun `each request is a signed JSON body asking for windows as long as the exchange allows`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            val download = downloader(strategy, server, NOW, SECRETS).download()
            assertTrue(download.errors.isEmpty(), "${download.errors}")

            val methods = mutableSetOf<String>()
            for (call in server.calls) {
                val body = Json.decodeFromString<Body>(checkNotNull(call.body))
                assertEquals("POST", call.method)
                assertEquals("application/json", call.contentType)
                assertEquals("https://api.crypto.com/exchange/v1/${body.method}", call.url)
                assertEquals("key-1", body.apiKey)
                assertEquals(body.id, body.nonce)
                assertTrue(Regex("^[0-9a-f]{64}$").matches(body.sig), body.sig)
                methods += body.method
                if (body.method == "private/user-balance") {
                    assertEquals(emptyMap(), body.params)
                    continue
                }
                val [from, to] = body.window()
                val most = if ("trades" in body.method || "order" in body.method) 7.days else 90.days
                assertTrue(to - from <= most, "${body.method} asks for at most $most: $from to $to")
            }
            assertEquals(
                setOf(
                    "private/get-trades",
                    "private/get-order-history",
                    "private/get-deposit-history",
                    "private/get-withdrawal-history",
                    "private/user-balance",
                ),
                methods,
            )
            assertTrue(download.exchanges.none { SECRETS.getValue("api key") in it.url || "sig" in it.url })
        }

    @Test
    fun `a purchase and a sale with their fees and a deposit from a wallet import into the exchange account once`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                val expected =
                    mapOf(
                        // 0.5 BTC bought for 20,000.27 USD less 0.001 BTC, 0.1 BTC sold for 4,100 USD less 0.52 USD.
                        "$EXCHANGE BTC" to "0.399",
                        "$EXCHANGE USD" to "-15900.79",
                        "$EXCHANGE CRO" to "1500.25",
                        "$FEES BTC" to "0.001",
                        "$FEES USD" to "0.52",
                        "CRONOS:cro1senderwallet CRO" to "-1500.25",
                    )
                assertEquals(expected, database.balances())
                assertEquals(2, database.exchanges())

                database.import(download, NOW + 1.hours).requireSaved()
                assertEquals(expected, database.balances(), "downloading again changes nothing")
            }
        }

    @Test
    fun `every order is kept with what the exchange says of it and its fill`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                val orders = database.read.ordersQueries
                val testOrders = database.testReads.sourceReadsQueries
                assertEquals("FILLED", testOrders.currentOrder(order(database, "o1")).awaitAsOne().state)
                assertEquals("OPEN", testOrders.currentOrder(order(database, "o3")).awaitAsOne().state)
                assertEquals(1, testOrders.fillsForOrder(order(database, "o1")).awaitAsList().size)
                assertTrue(testOrders.fillsForOrder(order(database, "o3")).awaitAsList().isEmpty())
                val record = testOrders.recordsForOrder(order(database, "o1")).awaitAsList().single()
                assertEquals(
                    mapOf(
                        "Average price" to "40000.54",
                        "Client order id" to "co-1",
                        "Order type" to "LIMIT",
                        "Time in force" to "GOOD_TILL_CANCEL",
                    ),
                    orders.orderAttributes(record.id).awaitAsList().associate { it.type to it.value_ },
                )
            }
        }

    @Test
    fun `an order that is cancelled later is the same order as its newer record says`() =
        runTest {
            val first = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, SECRETS).download()
            val cancelled = ORDERS.replace(""""status":"ACTIVE"""", """"status":"CANCELED"""")
            val later = downloader(strategy, FakeServer { call, _ -> answer(call, orders = cancelled) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(first).requireSaved()
                database.import(later, NOW + 1.hours).requireSaved()
                val o3 = order(database, "o3")
                assertEquals(
                    "CANCELLED",
                    database.testReads.sourceReadsQueries
                        .currentOrder(o3)
                        .awaitAsOne()
                        .state,
                )
                assertEquals(
                    2,
                    database.testReads.sourceReadsQueries
                        .recordsForOrder(o3)
                        .awaitAsList()
                        .size,
                )
            }
        }

    @Test
    fun `a trade with a fee of more than 18 decimals is unread and the others are imported`() =
        runTest {
            val precise =
                """{"code":0,"result":{"data":[
                  {"instrument_name":"BTC_USD","side":"SELL","traded_quantity":"0.1","traded_price":"41000.00",
                   "fees":"-0.5255701234567890123","fee_instrument_name":"USD","create_time":1700000000100,"trade_id":"t9","order_id":"o9"},
                  {"instrument_name":"BTC_USD","side":"SELL","traded_quantity":"0.1","traded_price":"41000.00",
                   "fees":"-0.525570123456789012","fee_instrument_name":"USD","create_time":1700000000200,"trade_id":"t10","order_id":"o10"}
                ]}}"""
            val download = downloader(strategy, FakeServer { call, _ -> answer(call, trades = precise) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                val report = database.import(download)
                report.requireSaved()
                // The oldest trade ends the first page and is asked for again with the second: one trade, a row in each answer.
                assertEquals(2, report.sources.single().unreadRows)
                assertEquals(1, database.exchanges())
                assertEquals("0.525570123456789012", database.balances()["$FEES USD"])
            }
        }

    @Test
    fun `a deposit from the app meets the app export of the transfer to the exchange in either order`() =
        runTest {
            val internal =
                """{"code":0,"result":{"deposit_list":[
                  {"id":"d9","amount":"1500.25","currency":"CRO","create_time":1700000001000,
                   "address":"INTERNAL_DEPOSIT","source_address":"","txid":"internal-1"}
                ]}}"""
            val download = downloader(strategy, FakeServer { call, _ -> answer(call, deposits = internal) }, NOW, SECRETS).download()
            for (appFirst in listOf(true, false)) {
                withInMemoryLedger { database ->
                    if (appFirst) database.importApp()
                    database.import(download).requireSaved()
                    if (!appFirst) database.importApp()
                    val balances = database.balances()
                    assertEquals("1500.25", balances["$EXCHANGE CRO"], "app first: $appFirst")
                    assertEquals("-1500.25", balances["$APP CRO"], "app first: $appFirst")
                    assertTrue(balances.keys.none { it.startsWith("Unidentified") }, "app first: $appFirst, $balances")
                }
            }
        }

    @Test
    fun `a withdrawal from before the exchange named networks is to the app`() =
        runTest {
            val early =
                """{"code":0,"result":{"withdrawal_list":[
                  {"id":"w1","amount":1.1485851,"fee":0,"currency":"BOSON","create_time":1700000001000,"status":"5",
                   "address":"6c0f1e9a-2b7d-4c55-9a40-3f1d8e2b7c11","network_id":"","txid":"0b9e6f4c-8d21-4a7f-b3c5-1e2d9f0a6b48"}
                ]}}"""
            val download =
                downloader(
                    strategy,
                    FakeServer {
                        call,
                        _,
                        ->
                        answer(call, deposits = EMPTY_DEPOSITS, withdrawals = early)
                    },
                    NOW,
                    SECRETS,
                ).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                assertEquals(
                    mapOf("$EXCHANGE BOSON" to "-1.1485851", "$APP BOSON" to "1.1485851"),
                    database.balances().filterKeys { "BOSON" in it },
                )
            }
        }

    @Test
    fun `the fee of a withdrawal comes off on top of what arrives`() =
        runTest {
            val sent =
                """{"code":0,"result":{"withdrawal_list":[
                  {"id":"w2","amount":4.5,"fee":0.008,"currency":"SOL","create_time":1700000001000,"status":"5",
                   "address":"solwallet","network_id":"SOL","txid":"sol-1"}
                ]}}"""
            val server = FakeServer { call, _ -> answer(call, deposits = EMPTY_DEPOSITS, withdrawals = sent) }
            val download = downloader(strategy, server, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                assertEquals(
                    mapOf("$EXCHANGE SOL" to "-4.508", "$FEES SOL" to "0.008", "SOL:solwallet SOL" to "4.5"),
                    database.balances().filterKeys { it.endsWith(" SOL") },
                )
            }
        }

    @Test
    fun `more deposits than a page holds are all fetched once each even at one millisecond`() =
        runTest {
            val start = DATA_TIME.toEpochMilliseconds()
            // The 200th and the 201st newest arrive together, where the first page ends.
            val times = List(250) { index -> start + if (index == 49) 50 else index }
            val server =
                FakeServer { call, _ ->
                    val body = Json.decodeFromString<Body>(checkNotNull(call.body))
                    if ("deposit" !in body.method) return@FakeServer answer(call)
                    val [from, to] = body.window()
                    val size = body.params.getValue("page_size").toInt()
                    val page =
                        times
                            .withIndex()
                            .filter { Instant.fromEpochMilliseconds(it.value) in from..<to }
                            .sortedByDescending { it.value }
                            .take(size)
                    ok(
                        page.joinToString(",", """{"code":0,"result":{"deposit_list":[""", "]}}") {
                            """{"id":"d${it.index}","amount":"1","currency":"CRO","create_time":${it.value},"address":"INTERNAL_DEPOSIT"}"""
                        },
                    )
                }
            val download = downloader(strategy, server, NOW, SECRETS).download()
            assertTrue(download.errors.isEmpty(), "${download.errors}")
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                assertEquals("250", database.balances()["$EXCHANGE CRO"])
            }
        }

    @Test
    fun `dates too old for the exchange are passed over and newer trades are fetched`() =
        runTest {
            val server =
                FakeServer { call, _ ->
                    val body = Json.decodeFromString<Body>(checkNotNull(call.body))
                    if (body.method == "private/get-trades" && body.window().first() < NOW - 180.days) {
                        HttpReply(400, """{"code":40005,"message":"Invalid date"}""")
                    } else {
                        answer(call)
                    }
                }
            val download = downloader(strategy, server, NOW, SECRETS).download()
            assertTrue(download.errors.isEmpty(), "${download.errors}")
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                assertEquals("0.399", database.balances()["$EXCHANGE BTC"])
            }
        }

    @Test
    fun `what the exchange holds is checked against the balances and a coin it leaves out is none`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                val checks = database.checkBalances(EXCHANGE).associateBy { it.asset }
                val btc = checks.getValue("BTC").points.single()
                assertEquals(0, btc.stated.compareTo(BigDecimal("0.4")), "BTC")
                assertEquals(NOW, btc.time, "as the server answered")
                val cro = checks.getValue("CRO").points.single()
                assertEquals(0, cro.stated.compareTo(BigDecimal.ZERO), "CRO isn't listed, so there is none")
            }
        }

    private fun answer(
        call: HttpCall,
        trades: String = TRADES,
        orders: String = ORDERS,
        deposits: String = DEPOSITS,
        withdrawals: String = EMPTY_WITHDRAWALS,
    ): HttpReply {
        val body = Json.decodeFromString<Body>(checkNotNull(call.body))
        if (body.method == "private/user-balance") return ok(HOLDINGS)
        val [from, to] = body.window()
        if (DATA_TIME !in from..<to) {
            return ok(
                if ("deposit" in body.method) {
                    EMPTY_DEPOSITS
                } else if ("withdrawal" in body.method) {
                    EMPTY_WITHDRAWALS
                } else {
                    EMPTY
                },
            )
        }
        return ok(
            when (body.method) {
                "private/get-trades" -> trades
                "private/get-order-history" -> orders
                "private/get-deposit-history" -> deposits
                else -> withdrawals
            },
        )
    }

    private suspend fun LedgerDatabase.import(
        download: Download,
        producedAt: Instant = NOW,
    ): ImportReport {
        val id = saveImportStrategy(strategy.name, StrategyJson.write(strategy))
        val connection = Connection(registerConnection("Crypto.com Exchange", id), "Crypto.com Exchange", strategy)
        return applyRequest(
            ImportRequest(time = producedAt.onTestDevice(), downloads = listOf(connection.read(download, producedAt, emptyMap()))),
        )
    }

    private fun ImportReport.requireSaved() = assertEquals(RequestStatus.SAVED, status, "$this")

    /** The app export's record of the CRO it sent to the exchange, thirty seconds before the exchange says it arrived. */
    private suspend fun LedgerDatabase.importApp() {
        val csv =
            listOf(
                "Timestamp (UTC),Transaction Description,Currency,Amount,To Currency,To Amount,Native Currency,Native Amount," +
                    "Native Amount (in USD),Transaction Kind,Transaction Hash",
                "2023-11-14 22:12:51,Withdraw to Exchange from App wallet,CRO,-1500.25,,,GBP,-90.0,-110.0,crypto_to_exchange_transfer,",
            ).joinToString("\n")
        val read = readFile(SourceFile("crypto_transactions_record_20231119_121744.csv", csv.encodeToByteArray()), NOW)
        val result = applyRequest(ImportRequest(listOf(assertIs<FileReading.Read>(read, "$read").file), NOW.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    private suspend fun order(
        database: LedgerDatabase,
        number: String,
    ): Long =
        database.read.ordersQueries
            .orderByNumber("Crypto.com order number", number)
            .awaitAsOne()

    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    /** The transactions on the exchange with legs in two assets or more. */
    private suspend fun LedgerDatabase.exchanges(): Int =
        testReads.ledgerReadsQueries
            .transactionsForAccount(EXCHANGE)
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

    @Serializable
    private data class Body(
        val id: String,
        val method: String,
        @SerialName("api_key")
        val apiKey: String,
        val nonce: String,
        val sig: String,
        val params: Map<String, String>,
    ) {
        fun window(): List<Instant> {
            val from = params["start_time"] ?: params.getValue("start_ts")
            val to = params["end_time"] ?: params.getValue("end_ts")
            return listOf(Instant.fromEpochMilliseconds(from.toLong()), Instant.fromEpochMilliseconds(to.toLong()))
        }
    }

    private companion object {
        val NOW = Instant.parse("2023-11-20T00:00:00Z")
        val DATA_TIME = Instant.fromEpochMilliseconds(1_700_000_000_000L)
        val SECRETS = mapOf("api key" to "key-1", "api secret" to "secret-1")
        const val EXCHANGE = "Crypto.com Exchange"
        const val FEES = "Crypto.com Exchange Fees"
        const val APP = "Crypto.com"
        const val EMPTY = """{"code":0,"result":{"data":[]}}"""
        const val EMPTY_DEPOSITS = """{"code":0,"result":{"deposit_list":[]}}"""
        const val EMPTY_WITHDRAWALS = """{"code":0,"result":{"withdrawal_list":[]}}"""

        const val HOLDINGS =
            """{"code":0,"result":{"data":[{"instrument_name":"USD","total_cash_balance":"1","position_balances":[
              {"instrument_name":"BTC","quantity":"0.4","reserved_qty":"0.1","market_value":"16000"}
            ]}]}}"""

        const val TRADES =
            """{"code":0,"result":{"data":[
              {"instrument_name":"BTC_USD","side":"BUY","traded_quantity":"0.5","traded_price":"40000.54",
               "fees":"0.001","fee_instrument_name":"BTC","create_time":1700000000000,"trade_id":"t1","order_id":"o1"},
              {"instrument_name":"BTC_USD","side":"SELL","traded_quantity":"0.1","traded_price":"41000.00",
               "fees":"-0.52","fee_instrument_name":"USD","create_time":1700000000100,"trade_id":"t2","order_id":"o2"}
            ]}}"""

        // o1 and o2 are the orders behind the two trades; o3 is a limit order still open, with no fills.
        const val ORDERS =
            """{"code":0,"result":{"data":[
              {"instrument_name":"BTC_USD","side":"BUY","quantity":"0.5","create_time":1700000000000,
               "order_id":"o1","client_oid":"co-1","order_type":"LIMIT","time_in_force":"GOOD_TILL_CANCEL",
               "status":"FILLED","limit_price":"40000.54","avg_price":"40000.54","update_time":1700000000050},
              {"instrument_name":"BTC_USD","side":"SELL","quantity":"0.1","create_time":1700000000100,
               "order_id":"o2","order_type":"MARKET","status":"FILLED","avg_price":"41000.00"},
              {"instrument_name":"BTC_USD","side":"BUY","quantity":"2","create_time":1700000000200,
               "order_id":"o3","order_type":"LIMIT","time_in_force":"GOOD_TILL_CANCEL",
               "status":"ACTIVE","limit_price":"30000.00"}
            ]}}"""

        const val DEPOSITS =
            """{"code":0,"result":{"deposit_list":[
              {"id":"d1","amount":"1500.25","currency":"CRO","create_time":1700000001000,
               "source_address":"cro1senderwallet","txid":"0xabc123","network_id":"CRONOS"}
            ]}}"""
    }
}
