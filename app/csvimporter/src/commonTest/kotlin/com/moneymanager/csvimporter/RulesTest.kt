package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.domain.model.rules.Strategy
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RulesTest {
    private val columns = listOf("Date", "Type", "Amount", "Note", "Currency", "Local currency")

    private fun strategy(rules: String) = csvStrategy(columns, rules)

    private val dated = """{ "then": { "time": { "read": "{Date}", "formats": ["yyyy-MM-dd"] }, $PAYMENT } }"""

    @Test
    fun `a rule applies only when all of its conditions hold`() {
        val strategy =
            strategy(
                """[$dated, { "if": [{ "value": "{Type}", "is": "Card" }, { "value": "{Note}", "blank": false }],
                     "then": { "description": "card: {Note}" } }]""",
            )
        val records = strategy.readRows(listOf("2026-01-02", "Card", "-5", "coffee"), listOf("2026-01-02", "Card", "-5", "")).records
        assertEquals(listOf("card: coffee", ""), records.map { it.description })
    }

    @Test
    fun `a rewrite is seen by the rules after it`() {
        // A rule never rewrites a column, so what it works out is a value of its own, which the rules after it read.
        val strategy =
            strategy(
                """[$dated, { "if": [{ "value": "{Type}", "is": "DD" }], "then": { "set": { "Kind": "Direct debit" } } },
                     { "if": [{ "value": "{Kind}", "is": "Direct debit" }], "then": { "description": "{Kind} {Note}" } }]""",
            )
        assertEquals(
            "Direct debit gas",
            strategy
                .readRows(listOf("2026-01-02", "DD", "-5", "gas"))
                .records
                .single()
                .description,
        )
    }

    @Test
    fun `single-valued slots keep the first claim and lists keep every claim`() {
        val strategy =
            strategy(
                """[$dated,
                    { "then": { "description": "first", "identifiers": { "Reference": "{Note}" } } },
                    { "then": { "description": "second", "identifiers": { "Type": "{Type}" } } }]""",
            )
        val record = strategy.readRows(listOf("2026-01-02", "Card", "-5", "r1")).records.single()
        assertEquals("first", record.description)
        assertEquals(setOf(TransactionIdentifier("Reference", "r1"), TransactionIdentifier("Type", "Card")), record.identifiers)
    }

    @Test
    fun `skip ends evaluation`() {
        val strategy =
            strategy(
                """[{ "if": [{ "value": "{Type}", "is": "Pending" }], "then": { "skip": "Not yet happened" } }, $dated]""",
            )
        val output = strategy.readRows(listOf("2026-01-02", "Pending", "-5", ""), listOf("2026-01-02", "Card", "-5", ""))
        assertEquals(1, output.records.size)
        assertEquals("Not yet happened", output.skipped.values.single())
        assertTrue(output.unread.isEmpty())
    }

    @Test
    fun `a template inserts record values and a blank attribute is omitted`() {
        val strategy = strategy("""[$dated, { "then": { "attributes": { "Kind": "{Type} payment", "Note": "Note: {Note}" } } }]""")
        val record = strategy.readRows(listOf("2026-01-02", "Card", "-5", "")).records.single()
        // A template with a blank value in it is blank, so nothing is said.
        assertEquals(mapOf("Kind" to "Card payment"), record.attributes)
    }

    @Test
    fun `sign conditions read amounts the way statements write them`() {
        val strategy =
            strategy(
                """[$dated, { "if": [{ "value": "{Amount}", "sign": "-" }], "then": { "description": "out" } },
                     { "if": [{ "value": "{Amount}", "sign": "+" }], "then": { "description": "in" } }]""",
            )
        val amounts = listOf("(1.00)", "-£1,000.50", "1,000", "£ 2.00", "0")
        val records = strategy.readRows(*amounts.map { listOf("2026-01-02", "", it, "") }.toTypedArray()).records
        assertEquals(listOf("out", "out", "in", "in", ""), records.map { it.description })
    }

    @Test
    fun `rules round-trip through JSON`() {
        val strategy =
            strategy(
                """[$dated, { "name": "Card", "if": [{ "value": ["{Note}", "{Type}"], "matches": "(?i)card", "not": true }],
                    "then": { "description": { "read": "{Note}", "cases": [{ "matches": "^(\\w+)", "gives": "$1" }] },
                              "attributes": { "Total": { "sum": ["{Amount}", "{Amount}"] } },
                              "record": { "key": "{Note}", "within": 60 } } }]""",
            )
        assertEquals(strategy, StrategyJson.read(StrategyJson.write(strategy)))
    }

    @Test
    fun `text comparisons trim but patterns see the raw value`() {
        val strategy =
            strategy(
                """[$dated, { "if": [{ "value": "{Type}", "is": "Card" }], "then": { "description": "equal" } },
                     { "if": [{ "value": "{Type}", "matches": "^Card$" }], "then": { "attributes": { "Exact": "yes" } } }]""",
            )
        val record = strategy.readRows(listOf("2026-01-02", " Card ", "-5", "")).records.single()
        assertEquals("equal", record.description)
        assertEquals(emptyMap(), record.attributes)
    }

    @Test
    fun `an absent value is blank and unequal and outside every list`() {
        val strategy =
            strategy(
                """[$dated, { "if": [{ "value": "{Note}", "blank": true }], "then": { "attributes": { "Blank": "yes" } } },
                     { "if": [{ "value": "{Note}", "is": "" }], "then": { "attributes": { "Equal": "yes" } } },
                     { "if": [{ "value": "{Note}", "is": ["a", "b"], "not": true }], "then": { "attributes": { "Outside": "yes" } } }]""",
            )
        val record = strategy.readRows(listOf("2026-01-02", "Card", "-5")).records.single()
        assertEquals(mapOf("Blank" to "yes", "Outside" to "yes"), record.attributes)
    }

    @Test
    fun `path comparisons compare two values of the record`() {
        val strategy =
            strategy(
                """[$dated, { "if": [{ "value": "{Currency}", "is": "{Local currency}" }], "then": { "description": "home" } }]""",
            )
        val records =
            strategy.readRows(listOf("2026-01-02", "", "-5", "", "GBP", "GBP"), listOf("2026-01-02", "", "-5", "", "GBP", "EUR")).records
        assertEquals(listOf("home", ""), records.map { it.description })
    }

    @Test
    fun `a value expression takes the first non-blank path and keeps it when the extraction misses`() {
        val strategy =
            strategy(
                """[$dated, { "then": { "description": [{ "read": ["{Note}", "{Type}"], "cases": [{ "matches": "^To (.+)$", "gives": "$1" }] },
                                                           "{Note}", "{Type}"] } }]""",
            )
        val records =
            strategy
                .readRows(
                    listOf("2026-01-02", "To Anna", "-5", ""),
                    listOf("2026-01-02", "Card", "-5", "Lunch"),
                    listOf("2026-01-02", "Card", "-5", ""),
                ).records
        assertEquals(listOf("Anna", "Lunch", "Card"), records.map { it.description })
    }

    @Test
    fun `asset codes strip a suffix case-insensitively`() {
        // A strategy strips what its source adds to a code with a case: there is no setting for suffixes.
        val strategy =
            strategy(
                """[{ "then": { "time": { "read": "{Date}", "formats": ["yyyy-MM-dd"] },
                     "lines": { "own": { "is": "own", "account": { "name": "Bank" }, "amount": "{Amount}",
                                         "asset": { "ticker": { "read": "{Currency}", "cases": [{ "matches": "^(.+?)(?i:\\.s)?$", "gives": "$1" }] } } },
                                "other": { "is": "claimed", "account": { "name": "Shop" } } } } }]""",
            )
        val tickers =
            strategy
                .readRows(listOf("2026-01-02", "", "-5", "", "ETH.S"), listOf("2026-01-02", "", "-5", "", "ETH.s"))
                .records
                .map { record ->
                    record.lines
                        .first()
                        .asset.identifiers
                        .single()
                        .value
                }
        assertEquals(listOf(AssetIdentifier.Ticker("ETH"), AssetIdentifier.Ticker("ETH")), tickers)
    }

    @Test
    fun `a capture sets each named group and claims its target`() {
        val strategy =
            textStrategy(
                """[{ "then": { "capture": "^(?<Date>\\d\\d/\\d\\d) (?<Description>.+?) +(?<Amount>-?[\\d.]+)$", "row": "new" } }]""",
            )
        val rows = strategy.rowsFromText(lines("02/01 Coffee shop   -3.50"))
        val record = strategy.read(rows).records.single()
        assertEquals("Coffee shop", record.description)
        assertEquals(listOf("Bank" to "-3.5", "Shop" to "3.5"), record.amounts())
    }

    @Test
    fun `a value set before the first capture starts every capture`() {
        val strategy =
            textStrategy(
                """[{ "then": { "capture": "^Statement for (?<Account>.+)$", "row": "every" } },
                    { "then": { "capture": "^(?<Date>\\d\\d/\\d\\d) (?<Description>.+?) +(?<Amount>-?[\\d.]+)$", "row": "new" } }]""",
            )
        val rows = strategy.rowsFromText(lines("Statement for Current", "02/01 Coffee   -3.50", "03/01 Tea   -2.00"))
        assertEquals(listOf("Current", "Current"), rows.map { row -> row.read("Account").single().value })
    }

    @Test
    fun `a capture that doesn't match stops its rule`() {
        val strategy =
            textStrategy(
                """[{ "then": { "capture": "^(?<Date>\\d\\d/\\d\\d) (?<Description>.+?) +(?<Amount>-?[\\d.]+)$", "set": { "Seen": "yes" }, "row": "new" } }]""",
            )
        assertEquals(emptyList(), strategy.rowsFromText(lines("Page 1 of 2")))
    }

    @Test
    fun `capture group names come in order and once each`() {
        assertEquals(listOf("b", "a"), groupNames("(?<b>x)(?<a>y)|(?<b>z)"))
    }

    @Test
    fun `a capture round-trips through JSON`() {
        val strategy =
            textStrategy("""[{ "if": [{ "value": "{@page}", "is": "1" }], "then": { "capture": "^(?<Date>\\d+)", "row": "every" } }]""")
        assertEquals(strategy, StrategyJson.read(StrategyJson.write(strategy)))
    }

    @Test
    fun `a condition has exactly one test`() {
        val problem =
            assertFailsWith<StrategyException> {
                strategy("""[{ "if": [{ "value": "{Type}", "is": "Card", "matches": "Card" }], "then": { "description": "x" } }]""")
            }
        assertEquals(listOf("rules[0].if[0]: a condition has one of is, matches, blank and sign"), problem.problems)
    }

    @Test
    fun `a time is read in the first format that fits`() {
        val strategy = strategy("""[{ "then": { "time": { "read": "{Date}", "formats": ["d MMM yyyy", "yyyy-MM-dd"] }, $PAYMENT } }]""")
        val times = strategy.readRows(listOf("2 Jan 2026", "", "-5"), listOf("2026-01-03", "", "-5")).records.map { it.time }
        assertEquals(listOf(LocalDate(2026, 1, 2), LocalDate(2026, 1, 3)).map { EventTime.DateOnly(it) }, times)
    }

    private fun textStrategy(text: String): Strategy =
        StrategyJson.read(
            """{ "name": "Text", "recognise": { "kind": "pdf", "if": [{ "value": "{@file}", "matches": "pdf" }] }, "text": $text,
                 "rules": [{ "then": { "time": { "read": "{Date}/2026", "formats": ["dd/MM/yyyy"] }, "description": "{Description}", $PAYMENT } }] }""",
        )

    private fun lines(vararg text: String) = text.mapIndexed { index, line -> TextLine(line, 1, index + 1, SourceRow(0, index)) }
}
