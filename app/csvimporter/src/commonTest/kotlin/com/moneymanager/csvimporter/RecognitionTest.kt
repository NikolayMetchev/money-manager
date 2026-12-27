package com.moneymanager.csvimporter

import com.moneymanager.domain.model.rules.FileKind
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which strategy fits a file: every one whose columns and conditions hold; if several do, a person chooses. */
class RecognitionTest {
    private fun table(
        name: String,
        vararg rows: List<String>,
    ) = Table(FileKind.CSV, name, rows.toList())

    private fun strategy(
        name: String,
        columns: List<String>,
        conditions: String = "",
        optional: List<String> = emptyList(),
    ) = StrategyJson.read(
        """{ "name": "$name", "recognise": { "kind": "csv", "columns": [${columns.joinToString { "\"$it\"" }}],
             "optional": [${optional.joinToString { "\"$it\"" }}]${if (conditions.isEmpty()) "" else """, "if": $conditions"""} } }""",
    )

    private fun fileIs(pattern: String) = """[{ "value": "{@file}", "matches": "$pattern" }]"""

    @Test
    fun `column mismatch returns null even with matching filename`() {
        val wise = strategy("Wise", listOf("ID", "Amount"), fileIs("^wise"))
        assertEquals(emptyList(), recognise(listOf(wise), table("wise.csv", listOf("Date", "Amount"))))
    }

    @Test
    fun `a file missing an optional column still matches by filename when nothing matches exactly`() {
        val koinly = strategy("Koinly", listOf("Date", "Amount"), fileIs("^koinly"), optional = listOf("Parent ID"))
        assertEquals(listOf(koinly), recognise(listOf(koinly), table("koinly.csv", listOf("Date", "Amount"), listOf("2026-01-01", "1"))))
    }

    @Test
    fun `a file with an unknown extra column is not misrouted by the tolerant fallback`() {
        val koinly = strategy("Koinly", listOf("Date", "Amount"), optional = listOf("Parent ID"))
        assertEquals(emptyList(), recognise(listOf(koinly), table("koinly.csv", listOf("Date", "Amount", "Label"))))
    }

    @Test
    fun `filename matching is case-insensitive and partial`() {
        val curve = strategy("Curve", listOf("Date"), fileIs("(?i)curve"))
        assertEquals(listOf(curve), recognise(listOf(curve), table("Export-CURVE-2026.csv", listOf("Date"), listOf("2026-01-01"))))
    }

    @Test
    fun `blank kind content rule matches empty values`() {
        val card = strategy("Card", listOf("Kind", "Amount"), """[{ "value": "{Kind}", "blank": true }]""")
        assertEquals(
            listOf(card),
            recognise(listOf(card), table("a.csv", listOf("Kind", "Amount"), listOf("viban_purchase", "1"), listOf("", "2"))),
        )
        assertEquals(emptyList(), recognise(listOf(card), table("a.csv", listOf("Kind", "Amount"), listOf("viban_purchase", "1"))))
    }

    @Test
    fun `null when only signal-bearing candidates exist and none match`() {
        val one = strategy("One", listOf("Date"), fileIs("^one"))
        val two = strategy("Two", listOf("Date"), """[{ "value": "{Date}", "is": "never" }]""")
        assertEquals(emptyList(), recognise(listOf(one, two), table("three.csv", listOf("Date"), listOf("2026-01-01"))))
    }

    @Test
    fun `a condition holds when at least one row says it`() {
        val fiat = strategy("Fiat", listOf("Kind"), """[{ "value": "{Kind}", "matches": "^viban_" }]""")
        assertEquals(listOf(fiat), recognise(listOf(fiat), table("a.csv", listOf("Kind"), listOf("other"), listOf("viban_deposit"))))
    }

    @Test
    fun `when several strategies fit a person chooses`() {
        val exact = strategy("Exact", listOf("Date", "Amount"))
        val tolerant = strategy("Tolerant", listOf("Date", "Amount"), optional = listOf("Notes"))
        assertEquals(listOf(exact, tolerant), recognise(listOf(exact, tolerant), table("a.csv", listOf("Date", "Amount"))))
    }
}
