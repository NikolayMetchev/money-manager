package com.moneymanager.core.strategy

import com.moneymanager.core.model.Standing
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class BybitTest {
    @Test
    fun `a spot trade and fee are one record and internal movements are skipped`() =
        runTest {
            val csv =
                """
                Uid,Type,Coin,Amount,Wallet Balance,Time(UTC)
                123,trade,USDT,-100,0,2025-01-01 10:00:00
                123,trade,BTC,0.01,0.01,2025-01-01 10:00:00
                123,tradingFee,BTC,-0.00001,0.00999,2025-01-01 10:00:00
                123,internalAccountTransferOut,BTC,-0.00999,0,2025-01-02 10:00:00
                """.trimIndent()
            val batch = assertIs<FileReading.Read>(readFile(SourceFile("spot.csv", csv.encodeToByteArray()), NOW)).file.batch
            assertTrue(batch.unread.isEmpty())
            val record = batch.records.single()
            assertEquals(listOf("-100", "0.00999"), record.lines.filter { it.standing == Standing.Own }.map { it.amount.toString() })
        }

    @Test
    fun `a signed request uses the server clock and the clock request is unsigned`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "history", "path": "/history", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://api.example", "auth": { "sign": {
                        "algorithm": "hmac-sha256",
                        "serverTime": { "path": "/clock", "read": { "read": "{time}", "formats": ["milliseconds"] } },
                        "message": ["{@millis}"],
                        "put": [{ "header": "timestamp", "value": "{@millis}" }],
                        "signature": { "header": "signature" } } } }""",
                )
            val server = FakeServer { call, _ -> if (call.url.endsWith("/clock")) ok("""{"time":1767225601000}""") else ok("{}") }
            val download = downloader(strategy, server, NOW, mapOf("api key" to "key", "api secret" to "secret")).download()
            assertTrue(download.errors.isEmpty())
            val (clock, history) = server.calls
            assertTrue(clock.headers.isEmpty())
            assertEquals("1767225601000", history.headers["timestamp"])
            assertTrue(history.headers.getValue("signature").length == 64)
        }

    private companion object {
        val NOW = Instant.parse("2026-01-01T00:00:00Z")
    }
}
