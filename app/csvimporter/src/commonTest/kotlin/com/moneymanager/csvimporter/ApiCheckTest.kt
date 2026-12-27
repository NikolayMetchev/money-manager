package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.readDownload
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

class ApiCheckTest {
    private fun problems(
        requests: String,
        api: String = """{ "url": "https://api.example" }""",
    ) = assertFailsWith<StrategyException> { apiStrategy(requests, api) }.problems

    /** The example in the design (docs/v2/design/import-engine/downloads.md), as it is written there. */
    private val example =
        StrategyJson.read(
            """
            {
              "name": "Example Bank API",
              "api": {
                "url": "https://api.bank.example",
                "connect": { "page": "https://bank.example/developers", "steps": ["Create a token.", "Paste it below."] },
                "auth": { "token": {} }
              },
              "requests": [
                {
                  "name": "accounts",
                  "path": "/accounts",
                  "items": "accounts",
                  "rules": [
                    { "then": { "account": { "name": "Example Bank", "ids": { "Example Bank account id": "{id}" } } } }
                  ]
                },
                {
                  "name": "details",
                  "for": "accounts",
                  "path": "/accounts/{@accounts.id}/identifiers",
                  "rules": [
                    { "then": { "account": {
                        "ids": { "Example Bank account id": "{@accounts.id}" },
                        "bank": { "country": "GB", "code": "{sort_code}", "number": "{number}" },
                        "owner": { "name": "{holder}" } } } }
                  ]
                },
                {
                  "name": "payments",
                  "for": "accounts",
                  "path": "/payments",
                  "query": { "account_id": "{@accounts.id}" },
                  "items": "payments",
                  "paging": { "kind": "token", "send": "cursor", "read": "{next}" },
                  "window": { "from": "since", "to": "before", "days": 90, "format": "iso", "goBack": 2000 },
                  "rules": [
                    { "if": [{ "value": "{status}", "is": "DECLINED" }], "then": { "void": "{reason}" } },
                    { "then": {
                        "time": { "read": "{created}", "formats": ["iso"] },
                        "description": "{reference}",
                        "identifiers": { "Example Bank payment id": "{id}" },
                        "lines": {
                          "own": {
                            "is": "own",
                            "account": { "ids": { "Example Bank account id": "{@accounts.id}" } },
                            "asset": { "currency": "{currency}" },
                            "amount": { "minor": "{amount}", "of": "{currency}" }
                          },
                          "other": { "is": "claimed", "account": { "name": ["{merchant.name}", "{counterparty.name}"] } }
                        } } }
                  ]
                }
              ]
            }
            """,
        )

    @Test
    fun `the design's example downloads and reads`() =
        runTest {
            val server =
                FakeServer { call, _ ->
                    when {
                        call.url.endsWith("/accounts") -> {
                            ok("""{ "accounts": [{ "id": "acc1" }] }""")
                        }

                        call.url.contains("/identifiers") -> {
                            ok("""{ "sort_code": "040004", "number": "12345678", "holder": "A Person" }""")
                        }

                        call.parameter("since").orEmpty() > "2026-05-02" -> {
                            ok("""{ "payments": [] }""")
                        }

                        call.parameter("before").orEmpty() <= "2026-05-02" -> {
                            ok("""{ "payments": [] }""")
                        }

                        else -> {
                            ok(
                                """{ "payments": [{ "id": "p1", "created": "2026-05-02T10:00:00Z", "reference": "Lunch",
                                                     "status": "SETTLED", "currency": "GBP", "amount": -500,
                                                     "merchant": { "name": "Cafe" } }] }""",
                            )
                        }
                    }
                }
            val now = Instant.parse("2026-06-01T00:00:00Z")

            val download = downloader(example, server, now, mapOf("token" to "t")).download()
            val output = example.readDownload(download.exchanges)

            assertEquals(emptyList(), download.errors)
            assertEquals("Bearer t", server.calls.first().headers["Authorization"])
            assertEquals(emptyList(), output.problems)
            assertEquals(listOf(listOf(null to "-5", "Cafe" to "5")), output.records.map { it.amounts() })
        }

    @Test
    fun `a strategy is for files or for an API`() {
        val both =
            assertFailsWith<StrategyException> {
                StrategyJson.read(
                    """{ "name": "Both", "recognise": { "kind": "csv", "columns": ["A"] }, "api": { "url": "https://api.example" },
                        "requests": [{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }] }""",
                )
            }
        assertEquals(listOf("recognise: a strategy is for files or for an API, not both"), both.problems)
    }

    @Test
    fun `requests name earlier requests`() {
        assertEquals(
            listOf("requests[0].for: no earlier request is called \"accounts\""),
            problems("""[{ "name": "payments", "for": "accounts", "path": "/p", "rules": $FETCH_ONLY }]"""),
        )
        assertEquals(
            listOf("requests[1].name: \"a\" is the name of another request"),
            problems("""[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }, { "name": "a", "path": "/b", "rules": $FETCH_ONLY }]"""),
        )
    }

    @Test
    fun `a request nothing reads is never needed`() {
        assertEquals(
            listOf("requests[0].rules: a request that no rule reads and no other request uses is never needed"),
            problems("""[{ "name": "a", "path": "/a" }]"""),
        )
    }

    @Test
    fun `paging and windows are checked`() {
        assertEquals(
            listOf("requests[0].paging.read: what gives the next page", "requests[0].window.goBack: at least one day"),
            problems(
                """[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY, "paging": { "kind": "token", "send": "cursor" },
                     "window": { "from": "start", "goBack": 0 } }]""",
            ),
        )
    }

    @Test
    fun `a server is asked over https and a request is signed one way`() {
        assertEquals(
            listOf("api.url: a server's address starts with https://", "api.auth: one of token, exchange, sign and jwt"),
            problems(
                """[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }]""",
                """{ "url": "ftp://api.example", "auth": { "token": {}, "exchange": { "url": "/token" } } }""",
            ),
        )
    }
}
