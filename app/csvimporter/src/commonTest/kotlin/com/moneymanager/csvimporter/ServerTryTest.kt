package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.tryServer
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ServerTryTest {
    private val now = Instant.parse("2026-06-01T00:00:00Z")

    private val signed =
        apiStrategy(
            """[{ "name": "accounts", "path": "/accounts", "items": "items", "rules": $FETCH_ONLY,
                  "paging": { "kind": "offset", "send": "ofs", "size": 1 } },
                { "name": "payments", "for": "accounts", "path": "/accounts/{@accounts.id}", "items": "items", "rules": $FETCH_ONLY,
                  "window": { "from": "start", "to": "end", "days": 30, "goBack": 365 },
                  "ok": [{ "value": "{ok}", "is": "yes" }] }]""",
            """{ "url": "https://bank.example", "auth": { "sign": {
                "algorithm": "hmac-sha256",
                "message": ["{@key}", { "sha256": ["{@path}"] }],
                "put": [{ "header": "X-Key", "value": "{@key}" }],
                "signature": { "header": "X-Signature" } } } }""",
        )

    @Test
    fun `a try sends one page of each request and shows no secret`() =
        runTest {
            val server =
                FakeServer { call, _ ->
                    if (call.url.contains("/accounts/")) {
                        ok("""{ "ok": "no", "message": "the key k3y-value is old" }""")
                    } else {
                        ok("""{ "items": [{ "id": "1" }, { "id": "2" }] }""")
                    }
                }

            val tried = tryServer(signed, mapOf("api key" to "k3y-value", "api secret" to "s3cret"), http = server, clock = { now })

            assertEquals(2, server.calls.size, "one page, for the first account and the newest window")
            assertEquals(listOf("accounts", "payments"), tried.calls.map { it.request })
            val first = tried.calls.first()
            assertEquals("{api key}", first.headers["X-Key"])
            assertEquals("{signature}", first.headers["X-Signature"])
            assertEquals("{api key}sha256(/accounts)", first.signed)
            assertEquals(2, tried.items.getValue("accounts").size)
            assertEquals("""{ "ok": "no", "message": "the key {api key} is old" }""", tried.calls.last().answer)
            assertEquals(listOf("payments"), tried.failed.keys.toList())
            assertEquals(1, tried.failed.getValue("payments").size)
            assertFalse(tried.toString().contains("k3y-value"))
            assertFalse(tried.toString().contains("s3cret"))
        }

    @Test
    fun `an exchanged token and what bought it are shown by name`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://bank.example", "auth": { "exchange": { "url": "/token" } } }""",
                )
            val server =
                FakeServer { call, _ -> ok(if (call.url.endsWith("/token")) """{ "access_token": "tok-123" }""" else "{}") }

            val tried = tryServer(strategy, mapOf("client id" to "me", "client secret" to "pw"), http = server, clock = { now })

            assertEquals("Basic {client id and client secret}", tried.calls.first().headers["Authorization"])
            assertEquals("""{ "access_token": "{token}" }""", tried.calls.first().answer)
            assertEquals("Bearer {token}", tried.calls.last().headers["Authorization"])
            assertNull(tried.calls.last().signed)
        }

    @Test
    fun `a try sends typed secrets only to the servers that were said`() =
        runTest {
            val server = FakeServer { _, _ -> ok("{}") }

            assertFailsWith<ServerNotAllowedException> {
                tryServer(signed, mapOf("api key" to "k", "api secret" to "s"), setOf("https://other.example"), server)
            }
            assertTrue(server.calls.isEmpty())
        }
}
