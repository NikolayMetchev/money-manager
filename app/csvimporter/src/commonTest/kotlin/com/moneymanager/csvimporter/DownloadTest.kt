package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.coverageKey
import com.moneymanager.tasks.Progress
import com.moneymanager.tasks.Steps
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

class DownloadTest {
    private val now = Instant.parse("2026-06-01T00:00:00Z")

    private fun items(vararg items: String) = """{ "items": [${items.joinToString()}] }"""

    private fun request(
        paging: String,
        more: String = "",
    ) = apiStrategy("""[{ "name": "items", "path": "/items", "items": "items", "paging": $paging$more, "rules": $FETCH_ONLY }]""")

    @Test
    fun `offset paging moves on by the page until a short page`() =
        runTest {
            val strategy = request("""{ "kind": "offset", "send": "ofs", "size": 2, "sizeParameter": "limit" }""")
            val server = FakeServer { _, before -> ok(if (before < 2) items("{}", "{}") else items("{}")) }

            val download = downloader(strategy, server, now).download()

            assertEquals(emptyList(), download.errors)
            assertEquals(listOf("0", "2", "4"), server.calls.map { it.parameter("ofs") })
            assertTrue(server.calls.all { it.parameter("limit") == "2" })
        }

    @Test
    fun `page numbers start at one`() =
        runTest {
            val strategy = request("""{ "kind": "offset", "send": "page", "pages": true, "size": 1 }""")
            val server = FakeServer { _, before -> ok(if (before < 1) items("{}") else items()) }

            downloader(strategy, server, now).download()

            assertEquals(listOf("1", "2"), server.calls.map { it.parameter("page") })
        }

    @Test
    fun `paging by the oldest time stops at what was fetched before`() =
        runTest {
            val strategy =
                request(
                    """{ "kind": "oldest", "send": "before", "read": "created", "formats": ["iso"], "size": 2, "sizeParameter": "limit" }""",
                )
            val pages =
                listOf(
                    items("""{ "created": "2026-05-30T00:00:00Z" }""", """{ "created": "2026-05-25T00:00:00Z" }"""),
                    items("""{ "created": "2026-05-19T00:00:00Z" }""", """{ "created": "2026-05-18T00:00:00Z" }"""),
                    items("""{ "created": "2026-05-01T00:00:00Z" }"""),
                )
            val server = FakeServer { _, before -> ok(pages[before]) }
            val key = coverageKey("GET", "/items", emptyList())

            val download = downloader(strategy, server, now).download(coverage = mapOf(key to Instant.parse("2026-05-27T00:00:00Z")))

            assertEquals(2, server.calls.size, "the second page reached past what was fetched before")
            assertNull(server.calls[0].parameter("before"))
            assertEquals(listOf("limit" to "2", "before" to "2026-05-25T00:00:00Z"), server.calls[1].query())
            assertEquals(mapOf(key to now), download.coverage)
        }

    @Test
    fun `paging by the oldest time goes on past a short page until an empty one`() =
        runTest {
            val strategy =
                request("""{ "kind": "oldest", "send": "before", "read": "created", "formats": ["iso"], "size": 100 }""")
            // A server answering a month at a time, the oldest item of it first.
            val pages =
                listOf(
                    items("""{ "created": "2026-05-25T00:00:00Z" }""", """{ "created": "2026-05-30T00:00:00Z" }"""),
                    items("""{ "created": "2026-04-18T00:00:00Z" }""", """{ "created": "2026-04-19T00:00:00Z" }"""),
                    items(),
                )
            val server = FakeServer { _, before -> ok(pages[before]) }

            val download = downloader(strategy, server, now).download()

            assertEquals(emptyList(), download.errors)
            assertEquals(
                listOf(null, "2026-05-25T00:00:00Z", "2026-04-18T00:00:00Z"),
                server.calls.map { it.parameter("before") },
            )
        }

    @Test
    fun `paging by the oldest time can ask again for the items at that very time`() =
        runTest {
            val strategy =
                request("""{ "kind": "oldest", "send": "before", "read": "at", "formats": ["milliseconds"], "add": 1 }""")
            val pages = listOf(items("""{ "at": 2000 }""", """{ "at": 1000 }"""), items("""{ "at": 1000 }"""))
            val server = FakeServer { _, before -> ok(pages[before]) }

            val download = downloader(strategy, server, now).download()

            assertEquals(emptyList(), download.errors)
            assertEquals(listOf(null, "1001"), server.calls.map { it.parameter("before") })
        }

    @Test
    fun `paging by the oldest time ends at a page whose items say no time`() =
        runTest {
            val strategy = request("""{ "kind": "oldest", "send": "before", "read": "created", "formats": ["iso"] }""")
            val server = FakeServer { _, _ -> ok(items("{}")) }

            val download = downloader(strategy, server, now).download()

            assertEquals(emptyList(), download.errors)
            assertEquals(1, server.calls.size)
        }

    @Test
    fun `token paging stops on a blank token`() =
        runTest {
            val strategy = request("""{ "kind": "token", "send": "cursor", "read": "next" }""")
            val bodies = listOf("""{ "next": "abc", "items": [{}] }""", """{ "next": "", "items": [{}] }""")
            val server = FakeServer { _, before -> ok(bodies[before]) }

            downloader(strategy, server, now).download()

            assertEquals(listOf(null, "abc"), server.calls.map { it.parameter("cursor") })
        }

    @Test
    fun `paging by id starts one past the last`() =
        runTest {
            val strategy = request("""{ "kind": "last", "send": "fromId", "read": "id", "add": 1, "size": 2 }""")
            val server =
                FakeServer { _, before -> ok(if (before == 0) items("""{ "id": 7 }""", """{ "id": 9 }""") else items("""{ "id": 10 }""")) }

            downloader(strategy, server, now).download()

            assertEquals(listOf(null, "10"), server.calls.map { it.parameter("fromId") })
        }

    @Test
    fun `a later download goes on after the last id of each question`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                      { "name": "pairs", "path": "/pairs", "items": "items", "rules": $FETCH_ONLY },
                      { "name": "trades", "for": "pairs", "path": "/trades", "query": { "symbol": "{@pairs.symbol}", "fromId": "0" },
                        "items": "items", "rules": $FETCH_ONLY,
                        "paging": { "kind": "last", "send": "fromId", "read": "id", "add": 1, "size": 2,
                                    "sizeParameter": "limit", "resume": true } }
                    ]""",
                )

            fun server(trades: (String?) -> String) =
                FakeServer { call, _ ->
                    if (call.url.endsWith("/pairs")) {
                        ok(items("""{ "symbol": "A" }""", """{ "symbol": "B" }"""))
                    } else {
                        ok(trades(call.parameter("symbol").takeIf { call.parameter("fromId") == "0" }))
                    }
                }
            val first = server { symbol -> if (symbol == "A") items("""{ "id": 7 }""") else items() }
            val added = downloader(strategy, first, now).download().exchanges
            val later = server { items() }
            val full = server { items() }

            downloader(strategy, later, now).download(added = added)
            downloader(strategy, full, now).download(added = added, full = true)

            assertEquals(listOf("8", "0"), later.calls.drop(1).map { it.parameter("fromId") })
            assertEquals(listOf("0", "0"), full.calls.drop(1).map { it.parameter("fromId") })
        }

    @Test
    fun `what is closed is asked once more and then not again`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                      { "name": "pairs", "path": "/pairs", "items": "items", "rules": $FETCH_ONLY },
                      { "name": "trades", "for": "pairs", "path": "/trades", "query": { "symbol": "{@pairs.symbol}" },
                        "closed": [{ "value": "{@pairs.status}", "is": "BREAK" }], "items": "items", "rules": $FETCH_ONLY }
                    ]""",
                )
            var coverage = emptyMap<String, Instant>()

            suspend fun asked(
                status: String,
                at: Instant,
            ): Int {
                val server =
                    FakeServer { call, _ ->
                        if (call.url.endsWith("/pairs")) ok(items("""{ "symbol": "A", "status": "$status" }""")) else ok(items())
                    }
                coverage = coverage + downloader(strategy, server, at).download(coverage = coverage).coverage
                return server.calls.size - 1
            }

            assertEquals(1, asked("TRADING", now))
            assertEquals(1, asked("BREAK", now + 1.days))
            assertEquals(0, asked("BREAK", now + 2.days))
            assertEquals(1, asked("TRADING", now + 3.days))
            assertEquals(1, asked("BREAK", now + 4.days))
            assertEquals(0, asked("BREAK", now + 5.days))
        }

    @Test
    fun `a window the server won't answer is passed over and a failed one stops the walk`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "items", "path": "/items", "items": "items", "rules": $FETCH_ONLY,
                       "window": { "from": "start", "to": "end", "days": 10, "goBack": 30,
                                   "skip": [{ "value": "{code}", "is": "-1127" }] } }]""",
                )
            val outOfRange = FakeServer { _, before -> if (before == 0) HttpReply(400, """{ "code": -1127 }""") else ok(items()) }

            val skipped = downloader(strategy, outOfRange, now).download()

            assertEquals(emptyList(), skipped.errors)
            assertEquals(now, skipped.coverage.values.single())
            assertEquals(outOfRange.calls.size - 1, skipped.exchanges.size)

            val failing = FakeServer { _, _ -> HttpReply(500, "{}") }
            val failed = downloader(strategy, failing, now).download()

            assertEquals(1, failing.calls.size)
            assertEquals(1, failed.errors.size)
            assertEquals(emptyMap(), failed.coverage)
        }

    @Test
    fun `coverage starts the first window later`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "items", "path": "/items", "items": "items", "rules": $FETCH_ONLY,
                       "window": { "from": "start", "to": "end", "days": 5, "goBack": 365, "format": "milliseconds" } }]""",
                )
            val server = FakeServer { _, _ -> ok(items()) }
            val key = coverageKey("GET", "/items", emptyList())

            downloader(strategy, server, now).download(coverage = mapOf(key to now))

            assertTrue(server.calls.size <= 3)
            val end = Instant.fromEpochMilliseconds(checkNotNull(server.calls.last().parameter("end")).toLong())
            assertTrue(now - end <= 1.milliseconds)
        }

    @Test
    fun `a later download fetches only the windows since the last`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "items", "path": "/items", "items": "items", "rules": $FETCH_ONLY,
                       "window": { "from": "start", "to": "end", "days": 30, "goBack": 365 } }]""",
                )
            val first = FakeServer { _, _ -> ok(items()) }
            val download = downloader(strategy, first, now).download()
            val second = FakeServer { _, _ -> ok(items()) }

            downloader(strategy, second, now + 10.days).download(coverage = download.coverage)

            assertTrue(first.calls.size > 10)
            assertTrue(second.calls.size <= 2, "${second.calls.size} requests")
            val firstStarts = first.calls.map { it.parameter("start") }.toSet()
            assertTrue(second.calls.dropLast(1).all { it.parameter("start") in firstStarts })
        }

    @Test
    fun `requests to one path with different questions each have their own coverage`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                      { "name": "deposits", "path": "/history", "query": { "type": "deposit" }, "items": "items", "rules": $FETCH_ONLY,
                        "window": { "from": "start", "days": 30, "goBack": 90 } },
                      { "name": "withdrawals", "path": "/history", "query": { "type": "withdrawal" }, "items": "items", "rules": $FETCH_ONLY,
                        "window": { "from": "start", "days": 30, "goBack": 90 } }
                    ]""",
                )
            val server = FakeServer { call, _ -> if (call.parameter("type") == "withdrawal") HttpReply(500, "{}") else ok(items()) }

            val download = downloader(strategy, server, now).download()

            assertEquals(setOf(coverageKey("GET", "/history", listOf("type" to "deposit"))), download.coverage.keys)
        }

    @Test
    fun `a full download ignores the coverage`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "items", "path": "/items", "items": "items", "rules": $FETCH_ONLY,
                       "window": { "from": "start", "days": 30, "goBack": 365 } }]""",
                )
            val key = coverageKey("GET", "/items", emptyList())
            val incremental = FakeServer { _, _ -> ok(items()) }
            val full = FakeServer { _, _ -> ok(items()) }

            downloader(strategy, incremental, now).download(coverage = mapOf(key to now))
            downloader(strategy, full, now).download(coverage = mapOf(key to now), full = true)

            assertTrue(full.calls.size > incremental.calls.size)
        }

    @Test
    fun `a request is made for each item of another and reads the item it was asked about`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                      { "name": "accounts", "path": "/accounts", "items": "accounts", "rules": $FETCH_ONLY },
                      { "name": "payments", "for": "accounts", "if": [{ "value": "{@accounts.type}", "is": "current" }],
                        "path": "/accounts/{@accounts.id}/payments", "query": { "currency": "{@accounts.currency}" },
                        "items": "payments", "rules": $FETCH_ONLY }
                    ]""",
                )
            val server =
                FakeServer { call, _ ->
                    if (call.url.endsWith("/accounts")) {
                        ok(
                            """{ "accounts": [{ "id": "a1", "type": "current", "currency": "GBP" },
                                             { "id": "a2", "type": "loan", "currency": "GBP" },
                                             { "id": "a3", "type": "current", "currency": "EUR" }] }""",
                        )
                    } else {
                        ok("""{ "payments": [] }""")
                    }
                }

            val download = downloader(strategy, server, now).download()

            assertEquals(
                listOf(
                    "https://api.example/accounts",
                    "https://api.example/accounts/a1/payments?currency=GBP",
                    "https://api.example/accounts/a3/payments?currency=EUR",
                ),
                server.calls.map { it.url },
            )
            assertEquals(
                Json.parseToJsonElement("""{ "id": "a3", "type": "current", "currency": "EUR" }"""),
                download.exchanges
                    .last()
                    .scopes
                    .getValue("accounts"),
            )
        }

    @Test
    fun `a request whose every item is read has to be kept`() {
        val refused =
            assertFailsWith<StrategyException> {
                apiStrategy(
                    """[
                      { "name": "deposits", "path": "/deposits", "items": "deposits", "keep": false, "rules": $FETCH_ONLY },
                      { "name": "trades", "path": "/trades", "query": { "coin": "{@deposits[*].coin}" }, "items": "trades",
                        "rules": $FETCH_ONLY }
                    ]""",
                )
            }

        assertTrue("requests[0].keep" in refused.message.orEmpty())
    }

    @Test
    fun `a list reads everything a request returned`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                      { "name": "deposits", "path": "/deposits", "items": "deposits", "rules": $FETCH_ONLY },
                      { "name": "pairs", "path": "/pairs", "items": "pairs", "keep": false },
                      { "name": "trades", "for": "pairs",
                        "if": [{ "value": "{@pairs.base}", "is": ["{@deposits[*].coin}"] }, { "value": "{@pairs.quote}", "is": "USDT" }],
                        "path": "/trades", "query": { "symbol": "{@pairs.symbol}" }, "items": "trades", "rules": $FETCH_ONLY }
                    ]""",
                )
            val server =
                FakeServer { call, _ ->
                    when {
                        call.url.endsWith("/deposits") -> {
                            ok("""{ "deposits": [{ "coin": "BTC" }] }""")
                        }

                        call.url.endsWith("/pairs") -> {
                            ok(
                                """{ "pairs": [{ "symbol": "BTCUSDT", "base": "BTC", "quote": "USDT" },
                                              { "symbol": "ETHUSDT", "base": "ETH", "quote": "USDT" },
                                              { "symbol": "SOLUSDT", "base": "SOL", "quote": "USDT" },
                                              { "symbol": "BTCEUR", "base": "BTC", "quote": "EUR" }] }""",
                            )
                        }

                        else -> {
                            ok("""{ "trades": [] }""")
                        }
                    }
                }
            val earlier = mapOf("deposits" to listOf(Json.parseToJsonElement("""{ "coin": "SOL" }""")))

            val download = downloader(strategy, server, now).download(earlier = earlier)

            assertEquals(listOf("BTCUSDT", "SOLUSDT"), server.calls.mapNotNull { it.parameter("symbol") })
            assertEquals(listOf(false), download.exchanges.filter { it.request == "pairs" }.map { it.keep })
        }

    @Test
    fun `an error in a normal response fails the request`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "items", "path": "/items", "items": "result", "rules": $FETCH_ONLY,
                       "ok": [{ "value": "{error[0]}", "blank": true }] }]""",
                )
            val failing = FakeServer { _, _ -> ok("""{ "error": ["EAPI:Invalid key"], "result": [] }""") }
            val working = FakeServer { _, _ -> ok("""{ "error": [], "result": [] }""") }

            assertEquals(1, downloader(strategy, failing, now).download().errors.size)
            assertEquals(emptyList(), downloader(strategy, working, now).download().errors)
            val absent = FakeServer { _, _ -> ok("""{ "result": [] }""") }
            assertEquals(emptyList(), downloader(strategy, absent, now).download().errors)
        }

    @Test
    fun `too many requests waits as long as the server says and tries again`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "items", "path": "/items", "items": "items", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://api.example", "pace": { "every": 100 } }""",
                )
            val server =
                FakeServer { _, before -> if (before == 0) HttpReply(429, "{}", mapOf("retry-after" to "3")) else ok(items()) }
            val waits = mutableListOf<Long>()

            val download = downloader(strategy, server, now, waits = waits).download()

            assertEquals(2, server.calls.size)
            assertEquals(emptyList(), download.errors)
            assertEquals(listOf(3000L), waits)
        }

    @Test
    fun `repeated rate limits back off even when the server says to retry immediately`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "items", "path": "/items", "items": "items", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://api.example", "pace": { "wait": 1 } }""",
                )
            val server =
                FakeServer { _, before ->
                    when (before) {
                        0, 1 -> HttpReply(429, "{}", mapOf("retry-after" to "0"))
                        2 -> HttpReply(429, "{}")
                        3 -> HttpReply(429, "{}", mapOf("retry-after" to "30"))
                        else -> ok(items())
                    }
                }
            val waits = mutableListOf<Long>()

            val download = downloader(strategy, server, now, waits = waits).download()

            assertEquals(5, server.calls.size)
            assertEquals(emptyList(), download.errors)
            assertEquals(listOf(1000L, 2000L, 4000L, 30000L), waits)
        }

    @Test
    fun `each rate limited request waits at most one minute`() =
        runTest {
            val strategy = apiStrategy("""[{ "name": "items", "path": "/items", "items": "items", "rules": $FETCH_ONLY }]""")
            val server = FakeServer { _, _ -> HttpReply(429, "{}") }
            val waits = mutableListOf<Long>()

            val download = downloader(strategy, server, now, waits = waits).download()

            assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 29000L), waits)
            assertEquals(7, server.calls.size)
            assertEquals(1, download.errors.size)
        }

    @Test
    fun `requests are sent side by side and a path that waits holds up no other`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                        { "name": "first", "path": "/slow", "every": 5000, "query": { "type": "1" }, "items": "items",
                          "rules": $FETCH_ONLY },
                        { "name": "second", "path": "/slow", "every": 5000, "query": { "type": "2" }, "items": "items",
                          "rules": $FETCH_ONLY },
                        { "name": "other", "path": "/other", "items": "items", "rules": $FETCH_ONLY },
                        { "name": "more", "path": "/more", "items": "items", "rules": $FETCH_ONLY }
                    ]""",
                    """{ "url": "https://api.example", "pace": { "every": 100 } }""",
                )
            val timed = TimedDownloader(this, strategy, FakeServer { _, _ -> ok(items()) }, now, latency = 1000)

            val download = timed.downloader.download()

            assertEquals(listOf("slow?type=1" to 0L, "other" to 100L, "more" to 200L, "slow?type=2" to 5000L), timed.sent)
            assertEquals(3, timed.most)
            assertEquals(listOf("first", "second", "other", "more"), download.exchanges.map { it.request })
        }

    @Test
    fun `a request waits for those it is asked for or reads all of while others go on`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                        { "name": "accounts", "path": "/accounts", "every": 1000, "items": "items", "rules": $FETCH_ONLY,
                          "paging": { "kind": "offset", "send": "page", "pages": true, "size": 1 } },
                        { "name": "payments", "for": "accounts", "path": "/payments", "query": { "id": "{@accounts.id}" },
                          "items": "items", "rules": $FETCH_ONLY },
                        { "name": "rates", "path": "/rates", "query": { "id": "{@accounts[*].id}" }, "items": "items",
                          "rules": $FETCH_ONLY },
                        { "name": "other", "path": "/other", "items": "items", "rules": $FETCH_ONLY }
                    ]""",
                )
            val server =
                FakeServer { call, _ ->
                    val page = call.parameter("page")
                    ok(if (page == null || page == "3") items() else items("""{ "id": "a$page" }"""))
                }
            val timed = TimedDownloader(this, strategy, server, now)

            val download = timed.downloader.download()

            val sent = timed.sent.toMap()
            assertEquals(0L, sent.getValue("other"))
            assertTrue(sent.getValue("payments?id=a1") >= 2000L, "$sent")
            assertTrue(sent.getValue("rates?id=a1%2C%20a2") >= 2000L, "$sent")
            assertEquals(
                listOf("accounts", "accounts", "accounts", "payments", "payments", "rates", "other"),
                download.exchanges.map { it.request },
            )
        }

    @Test
    fun `a refusal for asking too often holds up every path`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                        { "name": "first", "path": "/first", "items": "items", "rules": $FETCH_ONLY },
                        { "name": "second", "path": "/second", "items": "items", "rules": $FETCH_ONLY }
                    ]""",
                    """{ "url": "https://api.example", "pace": { "every": 100 } }""",
                )
            val server =
                FakeServer { _, before -> if (before == 0) HttpReply(429, "{}", mapOf("retry-after" to "3")) else ok(items()) }
            val timed = TimedDownloader(this, strategy, server, now)

            val download = timed.downloader.download()

            // The second was waiting its turn when the first was refused, and waits as long.
            assertEquals(emptyList(), download.errors)
            assertEquals(listOf("first", "second", "first"), timed.sent.map { it.first })
            assertTrue(timed.sent.drop(1).all { it.second >= 3000L }, "${timed.sent}")
        }

    @Test
    fun `progress counts the endpoints as each one finishes`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                        { "name": "first", "path": "/first", "items": "items", "rules": $FETCH_ONLY },
                        { "name": "second", "path": "/second", "every": 1000, "items": "items", "rules": $FETCH_ONLY }
                    ]""",
                )
            val shown = mutableListOf<Progress>()

            withContext(Steps { shown += it }) {
                TimedDownloader(this@runTest, strategy, FakeServer { _, _ -> ok(items()) }, now).downloader.download()
            }

            assertEquals(listOf(0, 1, 2), shown.map { it.processed }.distinct())
            assertTrue(shown.all { it.total == 2 })
            assertEquals("0 of 2 endpoints still downloading, 2 requests sent", shown.last().detail)
        }

    @Test
    fun `requests signed with a nonce don't overtake each other`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                        { "name": "first", "path": "/first", "method": "POST", "items": "items", "rules": $FETCH_ONLY },
                        { "name": "second", "path": "/second", "method": "POST", "items": "items", "rules": $FETCH_ONLY }
                    ]""",
                    """{ "url": "https://api.example", "auth": { "sign": {
                           "algorithm": "hmac-sha256", "message": ["{@body}"],
                           "put": [{ "form": "nonce", "value": "{@nonce}" }], "signature": { "header": "sign" } } } }""",
                )
            val server = FakeServer { _, _ -> ok(items()) }
            val timed = TimedDownloader(this, strategy, server, now, mapOf("api key" to "key", "api secret" to "secret"))

            timed.downloader.download()

            assertEquals(1, timed.most)
            assertEquals(2, server.calls.size)
        }

    @Test
    fun `what was fetched is covered when the server asks to be left alone`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                        { "name": "slow", "path": "/slow", "every": 1000, "items": "items", "rules": $FETCH_ONLY,
                          "window": { "from": "start", "days": 10, "goBack": 30 } },
                        { "name": "fast", "path": "/fast", "items": "items", "rules": $FETCH_ONLY,
                          "window": { "from": "start", "days": 10, "goBack": 30 } }
                    ]""",
                )
            val server =
                FakeServer { _, before -> if (before < 3) ok(items()) else HttpReply(429, "{}", mapOf("retry-after" to "120")) }

            val download = TimedDownloader(this, strategy, server, now).downloader.download()

            assertEquals(4, server.calls.size)
            assertEquals(setOf(coverageKey("GET", "/slow", emptyList()), coverageKey("GET", "/fast", emptyList())), download.coverage.keys)
            assertTrue(download.coverage.values.all { it < now })
            assertEquals(2, download.errors.size)
        }

    @Test
    fun `nothing more is asked once the server asks to wait longer than a request waits`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[
                        { "name": "first", "path": "/first", "items": "items", "rules": $FETCH_ONLY },
                        { "name": "second", "path": "/second", "items": "items", "rules": $FETCH_ONLY }
                    ]""",
                )
            val server = FakeServer { _, _ -> HttpReply(418, "{}", mapOf("retry-after" to "120")) }
            val waits = mutableListOf<Long>()
            val banned = strategy.copy(api = strategy.api?.let { it.copy(pace = it.pace.copy(tooMany = listOf(429, 418))) })

            val download = downloader(banned, server, now, waits = waits).download()

            assertEquals(1, server.calls.size)
            assertEquals(emptyList(), waits)
            assertEquals(2, download.errors.size)
        }
}
