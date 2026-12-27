package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Exchange
import com.moneymanager.apiimporter.readDownload
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Unread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class PrecisionTest {
    private val columns = listOf("Date", "Amount", "Balance", "Id")
    private val time = """"time": { "read": "{Date}", "formats": ["yyyy-MM-dd"] }"""

    @Test
    fun `a row with an amount of more than 18 decimals is unread and the others are read`() {
        val strategy = csvStrategy(columns, """[{ "then": { $time, $PAYMENT } }]""")
        val output = strategy.readRows(listOf("2026-01-02", TOO_PRECISE), listOf("2026-01-03", "-5"), listOf("2026-01-04", PRECISE))
        assertEquals(listOf(tooPrecise()), output.unread)
        assertEquals(
            listOf(
                listOf("Bank" to "-5", "Shop" to "5"),
                listOf("Bank" to PRECISE, "Shop" to PRECISE.removePrefix("-")),
            ),
            output.records.map { it.amounts() },
        )
    }

    @Test
    fun `zeros after the 18th decimal are not extra precision`() {
        val strategy = csvStrategy(columns, """[{ "then": { $time, $PAYMENT } }]""")
        val output = strategy.readRows(listOf("2026-01-02", PRECISE + "000"), listOf("2026-01-03", "-5." + "0".repeat(30)))
        assertEquals(emptyList(), output.unread)
        assertEquals(listOf(PRECISE, "-5"), output.records.map { it.amounts().first().second })
    }

    @Test
    fun `a stated balance of more than 18 decimals makes its row unread`() {
        val strategy =
            csvStrategy(
                columns,
                """[{ "then": { $time, $PAYMENT } },
                    { "then": { "lines": { "balance": { "is": "balance", "account": { "name": "Bank" }, "amount": "{Balance}" } } } }]""",
            )
        val output = strategy.readRows(listOf("2026-01-02", "-5", TOO_PRECISE), listOf("2026-01-03", "-5", "100"))
        assertEquals(listOf(tooPrecise()), output.unread)
        assertEquals(1, output.records.size)
    }

    @Test
    fun `part of a line with more than 18 decimals makes its row unread`() {
        val strategy =
            csvStrategy(
                columns,
                """[{ "then": { $time, $PAYMENT } },
                    { "then": { "lines": { "tax": { "partOf": "own", "amount": "{Balance}" } } } }]""",
            )
        assertEquals(listOf(tooPrecise()), strategy.readRows(listOf("2026-01-02", "-10", TOO_PRECISE)).unread)
    }

    @Test
    fun `an order for an amount or at a price of more than 18 decimals is unread`() {
        for (part in listOf("quantity", "quantityAgainst", "limit")) {
            val output =
                csvStrategy(columns, """[{ "then": { ${order(part)} } }]""")
                    .readRows(listOf("2026-01-02", TOO_PRECISE.removePrefix("-"), "", "1"), listOf("2026-01-02", "3", "", "2"))
            assertEquals(listOf(tooPrecise(TOO_PRECISE.removePrefix("-"))), output.unread, part)
            assertEquals(listOf("2"), output.orders.map { it.number.value }, part)
        }
    }

    @Test
    fun `a row whose order cannot be read gives no record either and is unread once`() {
        val strategy = csvStrategy(columns, """[{ "then": { $time, $PAYMENT, ${order("limit")} } }]""")
        val amount = TOO_PRECISE.removePrefix("-")
        val output = strategy.readRows(listOf("2026-01-02", amount, "", "1"))
        assertEquals(listOf(tooPrecise(amount)), output.unread)
        assertEquals(emptyList(), output.records)

        val orderAlone =
            csvStrategy(
                columns,
                """[{ "then": { $time, $PAYMENT, ${order("limit").replace("{Amount}", "{Balance}")} } }]""",
            ).readRows(listOf("2026-01-02", "-5", amount, "1"), listOf("2026-01-02", "-6", "7", "2"))
        assertEquals(listOf(tooPrecise(amount)), orderAlone.unread)
        assertEquals(listOf("-6"), orderAlone.records.map { it.amounts().first().second })
    }

    @Test
    fun `an item of a download with more than 18 decimals is unread and the others are read`() {
        val strategy =
            apiStrategy(
                """[{ "name": "payments", "path": "/payments", "items": "payments",
                     "rules": [{ "then": { "time": { "read": "{date}", "formats": ["yyyy-MM-dd"] },
                       "lines": { "own": { "is": "own", "account": { "name": "Bank" }, "asset": { "currency": "GBP" }, "amount": "{amount}" },
                                  "other": { "is": "claimed", "account": { "name": "Shop" } } } } }] }]""",
            )
        val body =
            """{ "payments": [{ "date": "2026-01-02", "amount": "-5" }, { "date": "2026-01-03", "amount": "$TOO_PRECISE" },
                              { "date": "2026-01-04", "amount": $TOO_PRECISE }] }"""
        val at = Instant.parse("2026-06-01T00:00:00Z")
        val output =
            strategy
                .readDownload(
                    listOf(Exchange("payments", "GET", "https://api.example/payments", emptyMap(), at, body, at, emptyMap())),
                )
        assertEquals(listOf(SourceRow(0, 1), SourceRow(0, 2)).map { Unread(it, reason(TOO_PRECISE)) }, output.unread)
        assertEquals(listOf("Bank" to "-5", "Shop" to "5"), output.records.single().amounts())
    }

    private fun order(measured: String) =
        """"order": { "number": { "Test order": "{Id}" }, "account": { "name": "Bank" }, "side": "buy", "state": "open",
                      "placed": { "read": "{Date}", "formats": ["yyyy-MM-dd"] }, "asset": { "ticker": "ETH" },
                      "against": { "currency": "GBP" }, "$measured": "{Amount}" }"""

    private fun tooPrecise(amount: String = TOO_PRECISE) = Unread(SourceRow(0, 1), reason(amount))

    private fun reason(amount: String) = "The amount $amount has more than 18 decimal places"

    private companion object {
        const val TOO_PRECISE = "-9.1234567890123456789"
        const val PRECISE = "-9.123456789012345678"
    }
}
