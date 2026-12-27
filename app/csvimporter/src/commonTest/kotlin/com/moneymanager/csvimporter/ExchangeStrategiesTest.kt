package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Exchange
import com.moneymanager.apiimporter.readDownload
import com.moneymanager.apiimporter.replay
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.domain.model.Standing
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class ExchangeStrategiesTest {
    @Test
    fun `form requests carry their parameters in the signed body and still replay by request address`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "ledger", "path": "/ledger", "method": "POST", "query": { "type": "all" }, "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://api.example", "formParameters": true, "auth": { "sign": {
                         "algorithm": "hmac-sha512", "message": ["{@path}", { "sha256": ["{@nonce}", "{@body}"] }],
                         "put": [{ "form": "nonce", "value": "{@nonce}" }], "signature": { "header": "signature" } } } }""",
                )
            val server = FakeServer { _, _ -> ok("{}") }
            val download = downloader(strategy, server, NOW, mapOf("api key" to "key", "api secret" to "secret")).download()
            assertTrue(download.errors.isEmpty())
            val call = server.calls.single()
            assertEquals("https://api.example/ledger", call.url)
            assertEquals("type=all&nonce=1767225600000", call.body)
            assertEquals("https://api.example/ledger?type=all", download.exchanges.single().url)
        }

    @Test
    fun `Revolut X trade uses both settled amounts and sends can come into the exchange`() {
        val strategy = builtInStrategies.single { it.name == "Revolut X" }
        val responses =
            listOf(
                "https://revx.revolut.com/api/1.0/transactions?types=buy%2Csell" to
                    """{"data":[{"id":"t1","type":"buy","status":"completed","created_date":1767225600000,
                          "source":{"currency":"GBP","amount":"100"},"destination":{"currency":"BTC","amount":"0.001"}}]}""",
                "https://revx.revolut.com/api/1.0/transactions?types=receive%2Creward%2Cun_stake%2Csend%2Cstake" to
                    """{"data":[{"id":"t2","type":"send","status":"completed","created_date":1767225600000,
                        "source":{"currency":"GBP","amount":"100","account":{"type":"revolut"}},
                        "destination":{"currency":"GBP","amount":"100","account":{"type":"revolut_x"}}}]}""",
            )
        val replay = strategy.replay(responses, NOW)
        assertTrue(replay.errors.isEmpty())
        val result = strategy.readDownload(replay.exchanges)
        assertTrue(result.unread.isEmpty())
        assertEquals(
            listOf("-100", "0.001", "100"),
            result.records
                .flatMap { it.lines }
                .filter { it.standing == Standing.Own }
                .map { it.amount.toString() },
        )
    }

    @Test
    fun `Coinbase card purchase names the reported fiat counter amount`() {
        val strategy = builtInStrategies.single { it.name == "Coinbase" }
        val responses =
            listOf(
                "https://api.coinbase.com/v2/accounts" to """{"data":[{"id":"wallet-1"}]}""",
                "https://api.coinbase.com/v2/accounts/wallet-1/transactions?order=desc" to
                    """{"data":[{"id":"buy-1","type":"buy","status":"completed","created_at":"2026-01-01T00:00:00Z",
                        "amount":{"amount":"0.01","currency":"BTC"},"native_amount":{"amount":"100","currency":"GBP"},
                        "buy":{"id":"order-1"}}]}""",
            )
        val replay = strategy.replay(responses, NOW)
        assertTrue(replay.errors.isEmpty())
        val result = strategy.readDownload(replay.exchanges)
        assertTrue(result.unread.isEmpty())
        val record = result.records.single()
        assertEquals(listOf("-100", "0.01"), record.lines.map { it.amount.toString() })
        assertTrue(record.lines.all { it.exchanged })
    }

    @Test
    fun `a Kraken withdrawal that failed gives back its fee`() {
        val strategy = builtInStrategies.single { it.name == "Kraken" }
        val body =
            """{"error":[],"result":{"ledger":{
                "L1":{"refid":"W1","time":1767225600,"type":"withdrawal","asset":"ZGBP","amount":"-50.0000","fee":"2.0000","balance":"0.0000"},
                "L2":{"refid":"W1","time":1767225700,"type":"withdrawal","asset":"ZGBP","amount":"50.0000","fee":"-2.0000","balance":"52.0000"},
                "L3":{"refid":"D1","time":1767225800,"type":"deposit","asset":"ZGBP","amount":"10.0000","fee":"0.0000","balance":"62.0000"}}}}"""
        val exchange = Exchange("ledger", "POST", "https://api.kraken.com/0/private/Ledgers", emptyMap(), NOW, body, NOW)
        val result = strategy.readDownload(listOf(exchange))
        assertTrue(result.unread.isEmpty())
        assertEquals(
            listOf(setOf("-52", "50", "2"), setOf("52", "-50", "-2"), setOf("10", "-10")),
            result.records.map { record ->
                record.lines
                    .filter { it.standing == Standing.Own || it.standing == Standing.Claimed }
                    .map { it.amount.toString() }
                    .toSet()
            },
        )
    }

    private companion object {
        val NOW = Instant.parse("2026-01-01T00:00:00Z")
    }
}
