package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.Download
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.read
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.registerConnection
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** PayPal's Transaction Search, through the built-in PayPal API strategy: a token exchange, each currency's balance and items. */
class PayPalApiTest {
    private val strategy = builtInStrategies.single { it.name == "PayPal API" }

    @Test
    fun `the client id and secret are exchanged for a token and the items of each currency are asked for in windows`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            val download = downloader(strategy, server, NOW, SECRETS).download()
            assertTrue(download.errors.isEmpty(), "${download.errors}")

            val exchange = server.calls.first()
            assertTrue(exchange.url.endsWith("/v1/oauth2/token"), exchange.url)
            assertEquals("Basic " + Base64.encode("client-1:secret-1".encodeToByteArray()), exchange.headers["Authorization"])
            assertEquals("grant_type=client_credentials", exchange.body)
            assertTrue(server.calls.drop(1).all { it.headers["Authorization"] == "Bearer $TOKEN" })
            // The token is never kept with what was downloaded.
            assertTrue(download.exchanges.none { it.url.endsWith("/v1/oauth2/token") || TOKEN in it.body })

            val searches = server.calls.filter { "/v1/reporting/transactions" in it.url }
            assertEquals(setOf("GBP", "USD"), searches.map { it.parameter("transaction_currency") }.toSet())
            for (search in searches) {
                assertEquals("1", search.parameter("page"))
                assertEquals("500", search.parameter("page_size"))
                assertEquals("all", search.parameter("fields"))
                val from = Instant.parse(search.parameter("start_date")!!)
                val to = Instant.parse(search.parameter("end_date")!!)
                assertTrue(to - from <= 31.days, "PayPal answers at most 31 days at once: $from to $to")
            }
        }

    @Test
    fun `items import into the PayPal account with fees conversions and balances`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, SECRETS).download()
            withInMemoryLedger { database ->
                database.import(download)
                assertEquals(
                    mapOf(
                        // £50 received less PayPal's £1.59 fee, £8 paid, and £10 changed into $12.50.
                        "PayPal GBP" to "30.41",
                        "PayPal USD" to "12.5",
                        "Alice Buyer GBP" to "-50",
                        "Coffee Roasters GBP" to "8",
                        "PayPal Fees GBP" to "1.59",
                    ),
                    database.balances(),
                )
                val checks = database.checkBalances("PayPal")
                assertEquals(listOf("GBP", "USD"), checks.map { it.asset }.sorted())
                assertTrue(checks.all { it.breaks.isEmpty() }, "$checks")
            }
        }

    @Test
    fun `the activity download and the API count each item once with its fee`() =
        runTest {
            val download = downloader(strategy, FakeServer { call, _ -> answer(call) }, NOW, SECRETS).download()
            for (csvFirst in listOf(true, false)) {
                withInMemoryLedger { database ->
                    if (csvFirst) database.importCsv()
                    database.import(download)
                    if (!csvFirst) database.importCsv()
                    assertEquals(
                        mapOf(
                            "PayPal GBP" to "30.41",
                            "PayPal USD" to "12.5",
                            "Alice Buyer GBP" to "-50",
                            "Coffee Roasters GBP" to "8",
                            "PayPal Fees GBP" to "1.59",
                        ),
                        database.balances(),
                        "CSV first: $csvFirst",
                    )
                }
            }
        }

    @Test
    fun `a rejected token exchange stops the download before any data request`() =
        runTest {
            val server =
                FakeServer { call, _ ->
                    if (call.url.endsWith("/v1/oauth2/token")) {
                        HttpReply(UNAUTHORISED, """{"error":"invalid_client","error_description":"Client Authentication failed"}""")
                    } else {
                        answer(call)
                    }
                }
            val download = downloader(strategy, server, NOW, SECRETS).download()
            assertTrue(download.errors.single().contains("Client Authentication failed"), "${download.errors}")
            assertEquals(listOf("/v1/oauth2/token"), server.calls.map { it.url.substringAfter("paypal.com") })
        }

    @Test
    fun `an unrecognised token error body stays out of the failure message`() =
        runTest {
            val page = "<html><body>Something went wrong at the gateway</body></html>"
            val server =
                FakeServer { call, _ -> if (call.url.endsWith("/v1/oauth2/token")) HttpReply(UNAUTHORISED, page) else answer(call) }
            val error = downloader(strategy, server, NOW, SECRETS).download().errors.single()
            assertTrue("HTTP 401" in error, error)
            assertTrue("gateway" !in error, error)
        }

    private fun answer(call: HttpCall): HttpReply =
        when {
            call.url.endsWith("/v1/oauth2/token") -> {
                ok("""{ "access_token": "$TOKEN", "expires_in": 32400 }""")
            }

            "/v1/reporting/balances" in call.url -> {
                ok(BALANCES)
            }

            "/v1/reporting/transactions" in call.url && call.parameter("start_date")?.startsWith("2026-11") == true -> {
                ok(if (call.parameter("transaction_currency") == "USD") USD_ITEMS else GBP_ITEMS)
            }

            else -> {
                ok("""{ "transaction_details": [] }""")
            }
        }

    private suspend fun LedgerDatabase.import(download: Download) {
        val id = saveImportStrategy(strategy.name, StrategyJson.write(strategy))
        val connection = Connection(registerConnection("PayPal", id), "PayPal", strategy)
        val result = applyRequest(ImportRequest(time = NOW.onTestDevice(), downloads = listOf(connection.read(download, NOW, emptyMap()))))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    private suspend fun LedgerDatabase.importCsv() {
        val csv = (listOf(CSV_COLUMNS) + CSV_ROWS).joinToString("\n") { it.joinToString(",") }
        val file = assertIs<FileReading.Read>(readFile(SourceFile("2026-11-01-2026-11-30.CSV", csv.encodeToByteArray()), NOW)).file
        val result = applyRequest(ImportRequest(listOf(file), NOW.onTestDevice()))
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
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
        val SECRETS = mapOf("client id" to "client-1", "client secret" to "secret-1")
        const val TOKEN = "token-abc"
        const val UNAUTHORISED = 401
        const val BALANCES =
            """{ "balances": [
                 { "currency": "GBP", "primary": true, "total_balance": { "currency_code": "GBP", "value": "30.41" } },
                 { "currency": "USD", "total_balance": { "currency_code": "USD", "value": "12.50" } }
               ] }"""

        fun item(
            id: String,
            code: String,
            time: String,
            amount: String,
            currency: String,
            balance: String,
            payer: String? = null,
            fee: String? = null,
            status: String = "S",
        ): String {
            val feeJson = fee?.let { """, "fee_amount": { "currency_code": "$currency", "value": "$it" }""" }.orEmpty()
            val payerJson = payer?.let { """, "payer_info": { "payer_name": { "alternate_full_name": "$it" } }""" }.orEmpty()
            return """{ "transaction_info": { "transaction_id": "$id", "transaction_event_code": "$code",
                "transaction_initiation_date": "$time", "transaction_status": "$status",
                "transaction_amount": { "currency_code": "$currency", "value": "$amount" },
                "ending_balance": { "currency_code": "$currency", "value": "$balance" }$feeJson,
                "transaction_subject": "Invoice 7" }$payerJson }"""
        }

        val CSV_COLUMNS =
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

        // The same items in the activity download, whose times are the profile's.
        val CSV_ROWS =
            listOf(
                listOf(
                    "20/11/2026",
                    "10:00:00",
                    "GMT",
                    "Alice Buyer",
                    "Express Checkout Payment",
                    "Completed",
                    "GBP",
                    "50.00",
                    "-1.59",
                    "48.41",
                    "",
                    "",
                    "48.41",
                    "PAY1",
                    "",
                ),
                listOf(
                    "21/11/2026",
                    "10:00:00",
                    "GMT",
                    "Coffee Roasters",
                    "Mobile Payment",
                    "Completed",
                    "GBP",
                    "-8.00",
                    "0.00",
                    "-8.00",
                    "",
                    "",
                    "40.41",
                    "PAY2",
                    "",
                ),
                listOf(
                    "22/11/2026",
                    "10:00:00",
                    "GMT",
                    "",
                    "General Currency Conversion",
                    "Completed",
                    "GBP",
                    "-10.00",
                    "0.00",
                    "-10.00",
                    "",
                    "",
                    "30.41",
                    "CNV1",
                    "",
                ),
                listOf(
                    "22/11/2026",
                    "10:00:00",
                    "GMT",
                    "",
                    "General Currency Conversion",
                    "Completed",
                    "USD",
                    "12.50",
                    "0.00",
                    "12.50",
                    "",
                    "",
                    "12.50",
                    "CNV2",
                    "",
                ),
            )

        // PayPal writes its times with an offset of "+0000".
        val GBP_ITEMS =
            """{ "transaction_details": [
                ${item("PAY1", "T0006", "2026-11-20T10:00:00+0000", "50.00", "GBP", "48.41", payer = "Alice Buyer", fee = "-1.59")},
                ${item("PAY2", "T0006", "2026-11-21T10:00:00+0000", "-8.00", "GBP", "40.41", payer = "Coffee Roasters")},
                ${item("CNV1", "T0200", "2026-11-22T10:00:00+0000", "-10.00", "GBP", "30.41")},
                ${item("DEN1", "T0006", "2026-11-23T10:00:00+0000", "-99.00", "GBP", "30.41", payer = "Coffee Roasters", status = "D")}
              ] }"""
        val USD_ITEMS =
            """{ "transaction_details": [ ${item("CNV2", "T0200", "2026-11-22T10:00:00+0000", "12.50", "USD", "12.50")} ] }"""
    }
}
