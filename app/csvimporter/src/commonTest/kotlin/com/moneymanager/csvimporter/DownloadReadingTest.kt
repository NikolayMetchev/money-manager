package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Exchange
import com.moneymanager.apiimporter.itemsByRequest
import com.moneymanager.apiimporter.readDownload
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class DownloadReadingTest {
    private val at = Instant.parse("2026-06-01T00:00:00Z")

    private fun exchange(
        request: String,
        body: String,
        scopes: Map<String, String> = emptyMap(),
        keep: Boolean = true,
    ) = Exchange(
        request,
        "GET",
        "https://api.example/$request",
        emptyMap(),
        at,
        body,
        at,
        scopes.mapValues { Json.parseToJsonElement(it.value) },
        keep,
    )

    private val payments =
        """[
          { "name": "accounts", "path": "/accounts", "items": "accounts", "rules": $FETCH_ONLY },
          { "name": "payments", "for": "accounts", "path": "/accounts/{@accounts.id}/payments", "items": "payments",
            "rules": [{ "then": {
              "time": { "read": "{created}", "formats": ["iso"] },
              "description": "{@accounts.name}: {reference}",
              "lines": { "own": { "is": "own", "account": { "name": "{@accounts.name}" }, "asset": { "currency": "GBP" }, "amount": "{amount}" },
                         "other": { "is": "claimed", "account": { "name": "Shop" } } } } }] }
        ]"""

    @Test
    fun `an item is a row read with the item it was asked about`() {
        val strategy = apiStrategy(payments)
        val account = """{ "id": "a1", "name": "Current" }"""

        val output =
            strategy.readDownload(
                listOf(
                    exchange("accounts", """{ "accounts": [$account] }"""),
                    exchange(
                        "payments",
                        """{ "payments": [{ "created": "2026-05-02T10:00:00Z", "reference": "Lunch", "amount": "-5.00" }] }""",
                        mapOf("accounts" to account),
                    ),
                ),
            )

        val record = output.records.single()
        assertEquals("Current: Lunch", record.description)
        assertEquals(listOf("Current" to "-5", "Shop" to "5"), record.amounts())
        val own = record.lines.first()
        assertEquals(setOf(SourceRow(1, 0)), own.rows)
        assertTrue(Place.JsonPath(1, "$.payments[0].amount") in own.places, "${own.places}")
    }

    @Test
    fun `an item of a response that isn't kept has no place`() {
        val strategy = apiStrategy(payments)
        val account = """{ "id": "a1", "name": "Current" }"""

        val output =
            strategy.readDownload(
                listOf(
                    exchange(
                        "payments",
                        """{ "payments": [{ "created": "2026-05-02T10:00:00Z", "reference": "Lunch", "amount": "-5.00" }] }""",
                        mapOf("accounts" to account),
                        keep = false,
                    ),
                ),
            )

        assertEquals(
            emptyList(),
            output.records
                .single()
                .lines
                .flatMap { it.places },
        )
    }

    @Test
    fun `an object's values are items whose keys are read as the key`() {
        val strategy =
            apiStrategy(
                """[{ "name": "ledger", "path": "/ledger", "items": "result.ledger[*]",
                     "rules": [{ "then": {
                       "time": { "read": "{time}", "formats": ["seconds"] },
                       "description": "{@key}",
                       "lines": { "own": { "is": "own", "account": { "name": "Kraken" }, "asset": { "currency": "GBP" }, "amount": "{amount}" },
                                  "other": { "is": "claimed", "account": { "name": "Bank" } } } } }] }]""",
            )

        val output =
            strategy.readDownload(
                listOf(
                    exchange(
                        "ledger",
                        """{ "result": { "ledger": { "L-1": { "time": 1780000000, "amount": "10" },
                                                    "L-2": { "time": 1780000100, "amount": "-4" } } } }""",
                    ),
                ),
            )

        assertEquals(listOf("L-1", "L-2"), output.records.map { it.description })
    }

    @Test
    fun `what a download returned is remembered for the next one`() {
        val strategy = apiStrategy(payments)
        val exchanges =
            listOf(
                exchange("accounts", """{ "accounts": [{ "id": "a1" }, { "id": "a2" }] }"""),
                exchange("accounts", """{ "accounts": [{ "id": "a3" }] }"""),
            )

        val ids = strategy.itemsByRequest(exchanges).getValue("accounts").map { it.toString() }

        assertEquals(listOf("""{"id":"a1"}""", """{"id":"a2"}""", """{"id":"a3"}"""), ids)
    }
}
