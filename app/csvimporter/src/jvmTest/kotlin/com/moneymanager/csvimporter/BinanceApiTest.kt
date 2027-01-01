package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.Download
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.itemsByRequest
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * Binance's REST API, through the built-in Binance strategy: signed requests for deposits, withdrawals, fiat, conversions,
 * Earn, small balances, distributions and wallet transfers, then trades for the pairs of the coins the person has had, and
 * what the spot wallet holds.
 */
class BinanceApiTest {
    private val strategy = builtInStrategies.single { it.name == "Binance" }

    @Test
    fun `every request but the list of pairs is signed and none is kept with its signature`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            val download = downloader(strategy, server, NOW, SECRETS).download()
            assertTrue(download.errors.isEmpty(), "${download.errors}")
            for (call in server.calls) {
                if ("exchangeInfo" in call.url) {
                    assertEquals(null, call.parameter("signature"), "the list of pairs is the same for everybody")
                    assertEquals(null, call.headers["X-MBX-APIKEY"])
                    continue
                }
                assertEquals("key-1", call.headers["X-MBX-APIKEY"], call.url)
                assertEquals("60000", call.parameter("recvWindow"))
                assertEquals(NOW.toEpochMilliseconds().toString(), call.parameter("timestamp"))
                val signature =
                    checkNotNull(
                        call
                            .query()
                            .last()
                            .takeIf { it.first == "signature" }
                            ?.second,
                    ) { call.url }
                assertTrue(Regex("^[0-9a-f]{64}$").matches(signature), signature)
            }
            assertTrue(download.exchanges.none { "signature" in it.url || "key-1" in it.headers.values })
            assertTrue(download.exchanges.none { "exchangeInfo" in it.url && it.keep }, "the list of pairs isn't kept")
        }

    @Test
    fun `each history asks for windows as long as Binance allows`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            downloader(strategy, server, NOW, SECRETS).download()
            for (call in server.calls) {
                val [from, to] = window(call) ?: continue
                val most =
                    when {
                        listOf("deposit", "withdraw", "fiat").any { it in call.url } -> 90.days
                        "assetDividend" in call.url -> 180.days
                        else -> 30.days
                    }
                assertTrue(to - from <= most, "${call.url} asks for at most $most")
            }
        }

    @Test
    fun `trades are asked about for the pairs of coins the person has had against the usual quotes`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            downloader(strategy, server, NOW, SECRETS).download()
            val symbols = server.calls.filter { "/api/v3/myTrades" in it.url }.map { checkNotNull(it.parameter("symbol")) }
            // DOGE was never had, and nobody trades XRP against XYZ.
            assertEquals(listOf("BTCUSDT", "ETHUSDT", "XRPBTC"), symbols.distinct())
            assertTrue(server.calls.filter { "/api/v3/myTrades" in it.url }.all { it.parameter("fromId") != null })
        }

    @Test
    fun `trades are walked by id and a second download asks for less history`() =
        runTest {
            val pages = mutableListOf<String>()
            val server =
                FakeServer { call, _ ->
                    if ("/api/v3/myTrades" in call.url && call.parameter("symbol") == "BTCUSDT") {
                        pages += checkNotNull(call.parameter("fromId"))
                        ok(if (call.parameter("fromId") == "0") pageOf() else "[]")
                    } else {
                        answer(call)
                    }
                }
            val first = downloader(strategy, server, NOW, SECRETS).download()
            assertEquals(listOf("0", "1001"), pages, "the next page starts after the last id")
            val firstCalls = server.calls.size
            val earlier = strategy.itemsByRequest(first.exchanges)
            downloader(strategy, server, NOW + 1.days, SECRETS).download(first.coverage, earlier)
            assertEquals(listOf("0", "1001", "0", "1001"), pages, "trades are asked about again from the first")
            assertTrue(server.calls.size - firstCalls < firstCalls / 2, "the histories start a week before what was fetched")
        }

    @Test
    fun `a window too old for the wallet transfers is passed over and the newer ones are still asked`() =
        runTest {
            val server =
                FakeServer { call, _ ->
                    val [from, _] = window(call) ?: listOf(NOW, NOW)
                    if ("asset/transfer" in call.url && from < NOW - 120.days) {
                        HttpReply(400, """{"code":-5026,"msg":"Start time query records range is too large"}""")
                    } else {
                        answer(call)
                    }
                }
            val download = downloader(strategy, server, NOW, SECRETS).download()
            assertTrue(download.errors.isEmpty(), "${download.errors}")
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                assertEquals("25", database.balances()["$FUNDING_WALLET USDT"])
            }
        }

    @Test
    fun `everything imports into the Binance account once`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                val expected =
                    mapOf(
                        // A deposit; a withdrawal of 100 and its fee of 1; a fill buying 0.1 BTC for 4000 and 4 commission, and
                        // one selling an ETH for 2000 less 2; a conversion of 20 USDT to BNB; a purchase of BTC with £200, £2 of
                        // it the fee; £500 in from a bank and £50 out.
                        "$BINANCE BTC" to "0.115",
                        "$BINANCE USDT" to "-2152",
                        "$BINANCE ETH" to "-1",
                        "$BINANCE BNB" to "0.06175936",
                        "$BINANCE GBP" to "250",
                        "$BINANCE XMR" to "-5.81",
                        "$BINANCE BUSD" to "1373.16013408",
                        "$BINANCE XRP" to "-0.17015309",
                        "$BINANCE ADA" to "-1.5",
                        "$BINANCE BHFT" to "10",
                        "$FEES BNB" to "0.000013",
                        "$FEES USDT" to "7",
                        "$FEES GBP" to "3",
                        "BTC:bc1qdepositaddr BTC" to "-0.01",
                        "ETH:0xwithdrawaddr USDT" to "100",
                        "$UNIDENTIFIED GBP" to "-451",
                        "Binance Earn XMR" to "5.81",
                        "Binance Earn BUSD" to "-1373.15993592",
                        "Binance Earn Rewards BUSD" to "-0.00019816",
                        "Binance Distribution BHFT" to "-10",
                        "$FUNDING_WALLET USDT" to "25",
                    )
                assertEquals(expected, database.balances())
                // The fiat purchase, the conversion, the two fills and the sweep of small balances.
                assertEquals(5, database.exchanges())

                database.import(download, NOW + 1.hours).requireSaved()
                assertEquals(expected, database.balances(), "downloading again changes nothing")
            }
        }

    @Test
    fun `a commission in BNB is paid out of the BNB the account holds`() =
        runTest {
            val bnb =
                """[{"symbol":"BTCUSDT","id":7,"orderId":70,"price":"40000.00","qty":"0.10000000","quoteQty":"4000.00",
                   "commission":"0.01000000","commissionAsset":"BNB","time":1700000005000,"isBuyer":true}]"""
            val download = downloader(strategy, FakeServer { call, _ -> answer(call, trades = bnb) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                val balances = database.balances()
                assertEquals("0.05175936", balances["$BINANCE BNB"])
                assertEquals("0.010013", balances["$FEES BNB"])
                assertEquals("-2148", balances["$BINANCE USDT"])
            }
        }

    @Test
    fun `what the spot wallet holds is all it holds and a coin it leaves out is none`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                val checks = database.checkBalances(BINANCE).associateBy { it.asset }
                assertEquals(
                    0,
                    checks
                        .getValue("BTC")
                        .points
                        .single()
                        .stated
                        .compareTo(BigDecimal("0.3")),
                    "BTC",
                )
                assertEquals(
                    0,
                    checks
                        .getValue("GBP")
                        .points
                        .single()
                        .stated
                        .compareTo(BigDecimal.ZERO),
                    "GBP isn't listed, so there is none",
                )
                assertEquals(
                    NOW,
                    checks
                        .getValue("GBP")
                        .points
                        .single()
                        .time,
                    "as the server answered",
                )
            }
        }

    @Test
    fun `a holding that can't be read states nothing`() =
        runTest {
            val bad = """[{"asset":"BTC","free":"invalid"}]"""
            val download = downloader(strategy, FakeServer { call, _ -> answer(call, holdings = bad) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                assertTrue(
                    database.testReads.decisionReadsQueries
                        .statedBalances(BINANCE)
                        .awaitAsList()
                        .isEmpty(),
                )
                assertEquals("0.115", database.balances()["$BINANCE BTC"], "the rest is imported")
            }
        }

    @Test
    fun `the first download of daily snapshots asks for a month and a later one only for newer days`() =
        runTest {
            val server = SnapshotServer()
            server.days = listOf(DAY_ONE to HELD, DAY_TWO to HELD)
            val first = downloader(strategy, server.server, NOW, SECRETS).download()
            assertTrue(first.errors.isEmpty(), "${first.errors}")
            val asked = server.asked.single()
            assertEquals(listOf(NOW - 29.days, NOW), window(asked))
            assertEquals("SPOT", asked.parameter("type"))
            assertEquals("30", asked.parameter("limit"))

            server.days = emptyList()
            val second = downloader(strategy, server.server, NOW + 1.days, SECRETS).download(first.coverage)
            assertEquals(listOf(DAY_TWO + 1.milliseconds, NOW + 1.days), window(server.asked.last()))
            assertTrue(second.coverage.keys.none { "accountSnapshot" in it }, "nothing new moves nothing on")
        }

    @Test
    fun `a download made before there were snapshots still fetches the month of them`() =
        runTest {
            val server = SnapshotServer()
            val before = downloader(strategy, server.server, NOW, SECRETS).download()
            val without = before.coverage.filterKeys { "accountSnapshot" !in it }
            downloader(strategy, server.server, NOW + 1.days, SECRETS).download(without)
            assertEquals(listOf(NOW - 28.days, NOW + 1.days), window(server.asked.last()))
        }

    @Test
    fun `each day's snapshot states all the spot wallet held at its end`() =
        runTest {
            val server = SnapshotServer()
            // The same balances on two days are two statements.
            server.days = listOf(DAY_ONE to HELD, DAY_TWO to HELD)
            val download = downloader(strategy, server.server, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download).requireSaved()
                val checks = database.checkBalances(BINANCE).associateBy { it.asset }
                val btc = checks.getValue("BTC").points
                assertEquals(listOf(DAY_ONE, DAY_TWO, NOW), btc.map { it.time })
                assertEquals(0, btc.first().stated.compareTo(BigDecimal("0.5")), "free and locked")
                val gbp = checks.getValue("GBP").points.first()
                assertEquals(DAY_ONE, gbp.time)
                assertEquals(0, gbp.stated.compareTo(BigDecimal.ZERO), "GBP isn't listed, so there was none")
            }
        }

    private inner class SnapshotServer {
        var days = emptyList<Pair<Instant, String>>()
        val asked = mutableListOf<HttpCall>()
        val server =
            FakeServer { call, _ ->
                if ("accountSnapshot" in call.url) {
                    asked += call
                    ok(snapshots(*days.toTypedArray()))
                } else {
                    answer(call)
                }
            }
    }

    @Suppress("CyclomaticComplexMethod") // One fixture for each endpoint of the exchange.
    private fun answer(
        call: HttpCall,
        trades: String = BTC_USDT_FILL,
        holdings: String = HOLDINGS,
    ): HttpReply {
        val path = call.url.substringAfter("api.binance.com").substringBefore('?')
        val window = window(call)
        val inWindow = window == null || (DATA_TIME >= window[0] && DATA_TIME < window[1])
        val first =
            call.parameter("offset").let { it == null || it == "0" } && call.parameter("page").let { it == null || it == "1" } &&
                call.parameter("current").let { it == null || it == "1" }
        val data = inWindow && first
        return ok(
            when (path) {
                "/sapi/v1/capital/deposit/hisrec" -> {
                    if (data) DEPOSITS else "[]"
                }

                "/sapi/v1/capital/withdraw/history" -> {
                    if (data) WITHDRAWALS else "[]"
                }

                "/sapi/v1/fiat/orders" -> {
                    fiat(
                        if (!data) {
                            ""
                        } else if (call.parameter("transactionType") == "0") {
                            FIAT_DEPOSIT
                        } else {
                            FIAT_WITHDRAWAL
                        },
                    )
                }

                "/sapi/v1/fiat/payments" -> {
                    fiat(if (data && call.parameter("transactionType") == "0") FIAT_PURCHASE else "")
                }

                "/sapi/v1/convert/tradeFlow" -> {
                    """{"list":[${if (data) CONVERSION else ""}],"moreData":false}"""
                }

                "/sapi/v1/simple-earn/flexible/history/subscriptionRecord" -> {
                    rows(if (data) EARN_SUBSCRIPTIONS else "")
                }

                "/sapi/v1/simple-earn/flexible/history/redemptionRecord" -> {
                    rows(if (data) EARN_REDEMPTION else "")
                }

                "/sapi/v1/simple-earn/flexible/history/rewardsRecord" -> {
                    rows(if (data) rewards(call.parameter("type")) else "")
                }

                "/sapi/v1/asset/dribblet" -> {
                    if (data) SMALL_BALANCES else """{"total":0,"userAssetDribblets":[]}"""
                }

                "/sapi/v1/asset/assetDividend" -> {
                    rows(if (data) DISTRIBUTION else "")
                }

                "/sapi/v1/asset/transfer" -> {
                    rows(if (data && call.parameter("type") == "MAIN_FUNDING") TO_FUNDING else "")
                }

                "/sapi/v3/asset/getUserAsset" -> {
                    holdings
                }

                "/sapi/v1/accountSnapshot" -> {
                    snapshots()
                }

                "/api/v3/exchangeInfo" -> {
                    PAIRS
                }

                "/api/v3/myTrades" -> {
                    when {
                        call.parameter("fromId") != "0" -> "[]"
                        call.parameter("symbol") == "BTCUSDT" -> trades
                        call.parameter("symbol") == "ETHUSDT" -> ETH_USDT_FILL
                        else -> "[]"
                    }
                }

                else -> {
                    error("Unexpected ${call.url}")
                }
            },
        )
    }

    private fun window(call: HttpCall): List<Instant>? {
        val from = call.parameter("startTime") ?: call.parameter("beginTime") ?: return null
        val to = checkNotNull(call.parameter("endTime"))
        return listOf(Instant.fromEpochMilliseconds(from.toLong()), Instant.fromEpochMilliseconds(to.toLong()))
    }

    private fun snapshots(vararg days: Pair<Instant, String>) =
        days.joinToString(",", """{"code":200,"msg":"","snapshotVos":[""", "]}") { [end, balances] ->
            """{"type":"spot","updateTime":${end.toEpochMilliseconds()},"data":{"totalAssetOfBtc":"0","balances":[$balances]}}"""
        }

    private fun fiat(items: String) = """{"code":"000000","message":"success","data":[$items],"total":1,"success":true}"""

    private fun rows(items: String) = """{"rows":[$items],"total":${if (items.isEmpty()) 0 else 1}}"""

    private fun rewards(type: String?) =
        when (type) {
            "BONUS" -> {
                """{"asset":"BUSD","rewards":"0.00006408","projectId":"BUSD001","type":"BONUS","time":1700000008000},
                   {"asset":"BUSD","rewards":"0.00007000","projectId":"BUSD001","type":"BONUS","time":1700000008500}"""
            }

            "REALTIME" -> {
                """{"asset":"BUSD","rewards":"0.00006408","productId":"BUSD001","type":"REALTIME","time":1700000008000}"""
            }

            else -> {
                ""
            }
        }

    /** A full page of fills of BTCUSDT, ids 1 to 1000, buying nothing. */
    private fun pageOf() =
        (1..1000).joinToString(",", "[", "]") { id ->
            """{"symbol":"BTCUSDT","id":$id,"orderId":$id,"price":"1","qty":"0","quoteQty":"0","commission":"0","commissionAsset":"USDT",
               "time":1700000005000,"isBuyer":true}"""
        }

    private suspend fun LedgerDatabase.import(
        download: Download,
        producedAt: Instant = NOW,
    ): ImportReport {
        val id = saveImportStrategy(strategy.name, StrategyJson.write(strategy))
        val connection = Connection(registerConnection("Binance", id), "Binance", strategy)
        return applyRequest(
            ImportRequest(time = producedAt.onTestDevice(), downloads = listOf(connection.read(download, producedAt, emptyMap()))),
        )
    }

    private fun ImportReport.requireSaved() = assertEquals(RequestStatus.SAVED, status, "$this")

    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    /** The transactions on Binance with legs in two assets or more. */
    private suspend fun LedgerDatabase.exchanges(): Int =
        testReads.ledgerReadsQueries
            .transactionsForAccount(BINANCE)
            .awaitAsList()
            .distinctBy { it.id }
            .count { transaction ->
                read.ledgerQueries
                    .transactionLegsWithAccounts(transaction.id)
                    .awaitAsList()
                    .filter { it.account == BINANCE }
                    .map { it.asset }
                    .distinct()
                    .size >= 2
            }

    private companion object {
        val NOW = Instant.parse("2023-11-20T00:00:00Z")
        val DATA_TIME = Instant.fromEpochMilliseconds(1_700_000_000_000L)
        val SECRETS = mapOf("api key" to "key-1", "api secret" to "secret-1")
        val DAY_ONE = Instant.parse("2023-11-17T23:59:59Z")
        val DAY_TWO = Instant.parse("2023-11-18T23:59:59Z")
        const val HELD = """{"asset":"BTC","free":"0.3","locked":"0.2"}"""
        const val BINANCE = "Binance"
        const val FEES = "Binance Fees"
        const val UNIDENTIFIED = "Unidentified"
        const val FUNDING_WALLET = "Binance Funding Wallet"

        const val DEPOSITS =
            """[{"id":"d1","coin":"BTC","amount":"0.01000000","status":1,"address":"bc1qdepositaddr","network":"BTC","txId":"onchain-dep-1",
                 "insertTime":1700000001000},
                {"id":"d2","coin":"BTC","amount":"5.00000000","status":0,"address":"bc1qpending","network":"BTC","txId":"onchain-dep-2",
                 "insertTime":1700000001500}]"""
        const val WITHDRAWALS =
            """[{"id":"w1","coin":"USDT","amount":"100.00000000","transactionFee":"1.00000000","status":6,"address":"0xwithdrawaddr",
                 "network":"ETH","txId":"onchain-wd-1","applyTime":"2023-11-14 22:13:20"}]"""
        const val FIAT_DEPOSIT = """{"orderNo":"fd1","fiatCurrency":"GBP","amount":"500.00", "indicatedAmount":"501.00",
            "totalFee":"1.00", "status":"Successful","createTime":1700000002000}"""
        const val FIAT_WITHDRAWAL = """{"orderNo":"fw1","fiatCurrency":"GBP","amount":"50.00",
            "status":"Successful","createTime":1700000002500}"""
        const val FIAT_PURCHASE =
            """{"orderNo":"fb1","sourceAmount":"200.0","fiatCurrency":"GBP","obtainAmount":"0.005","cryptoCurrency":"BTC","totalFee":"2.0",
                "status":"Completed","createTime":1700000003000}"""
        const val CONVERSION =
            """{"quoteId":"q1","orderId":942,"orderStatus":"SUCCESS","fromAsset":"USDT","fromAmount":"20","toAsset":"BNB",
                "toAmount":"0.06154036","createTime":1700000004000}"""
        const val BTC_USDT_FILL =
            """[{"symbol":"BTCUSDT","id":28457,"orderId":1000,"price":"40000.00","qty":"0.10000000","quoteQty":"4000.00",
                 "commission":"4.00000000","commissionAsset":"USDT","time":1700000005000,"isBuyer":true}]"""
        const val ETH_USDT_FILL =
            """[{"symbol":"ETHUSDT","id":28457,"orderId":2000,"price":"2000.00","qty":"1.00000000","quoteQty":"2000.00",
                 "commission":"2.00000000","commissionAsset":"USDT","time":1700000005500,"isBuyer":false}]"""
        const val EARN_SUBSCRIPTIONS =
            """{"purchaseId":26055,"asset":"XMR","amount":"5.81000000","time":1700000006000,"status":"SUCCESS"},
               {"purchaseId":26056,"asset":"XMR","amount":"1.00000000","time":1700000006100,"status":"PURCHASING"},
               {"purchaseId":26057,"asset":"XMR","amount":"400.00000000","time":1700000006200,"status":"SUCCESS","type":"TRANSFER",
                   "sourceAccount":"SPOT"}"""
        const val EARN_REDEMPTION =
            """{"redeemId":40607,"asset":"BUSD","amount":"1373.16000000","time":1700000007000,"projectId":"BUSD001","status":"PAID"}"""
        const val SMALL_BALANCES =
            """{"total":1,"userAssetDribblets":[{"operateTime":1700000009000,"totalTransferedAmount":"0.00023200",
                "totalServiceChargeAmount":"0.00000600","transId":45178372831,"userAssetDribbletDetails":[
                {"transId":4359321,"fromAsset":"XRP","amount":"0.17015309","transferedAmount":"0.00009100",
                    "serviceChargeAmount":"0.00000900",
                 "operateTime":1700000009000},
                {"transId":4359322,"fromAsset":"ADA","amount":"1.50000000","transferedAmount":"0.00014100",
                    "serviceChargeAmount":"0.00000400",
                 "operateTime":1700000009000}]}]}"""
        const val DISTRIBUTION =
            """{"id":1637366104,"amount":"10.00000000","asset":"BHFT","divTime":1700000010000,
                "enInfo":"BHFT distribution","tranId":2968885920},
                {"id":1637366105,"amount":"0.0000640800","asset":"BUSD","divTime":1700003608000,
                "enInfo":"Flexible","tranId":2968885921}"""
        const val TO_FUNDING =
            """{"asset":"USDT","amount":"25.00000000","type":"MAIN_FUNDING","status":"CONFIRMED",
                "tranId":11945860693,"timestamp":1700000011000},
               {"asset":"USDT","amount":"9.00000000","type":"MAIN_FUNDING","status":"PENDING",
                   "tranId":11945860694,"timestamp":1700000011500}"""
        const val HOLDINGS =
            """[{"asset":"BTC","free":"0.2","locked":"0.1","freeze":"0","withdrawing":"0","ipoable":"0","btcValuation":"0.3"},
                {"asset":"ETH","free":"0","locked":"0","freeze":"0","withdrawing":"0","ipoable":"0","btcValuation":"0"}]"""
        const val PAIRS =
            """{"timezone":"UTC","symbols":[
                {"symbol":"BTCUSDT","status":"TRADING","baseAsset":"BTC","quoteAsset":"USDT"},
                {"symbol":"ETHUSDT","status":"TRADING","baseAsset":"ETH","quoteAsset":"USDT"},
                {"symbol":"DOGEUSDT","status":"TRADING","baseAsset":"DOGE","quoteAsset":"USDT"},
                {"symbol":"XRPXYZ","status":"TRADING","baseAsset":"XRP","quoteAsset":"XYZ"},
                {"symbol":"XRPBTC","status":"TRADING","baseAsset":"XRP","quoteAsset":"BTC"}]}"""
    }
}
