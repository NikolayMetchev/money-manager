package com.moneymanager.csvimporter

import com.moneymanager.builtin.builtInStrategies
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StrategyJsonTest {
    private fun problems(text: String) = assertFailsWith<StrategyException> { StrategyJson.read(text) }.problems

    private fun problems(
        columns: List<String>,
        rules: String,
        more: String = "",
    ) = assertFailsWith<StrategyException> { csvStrategy(columns, rules, more) }.problems

    @Test
    fun `every built-in strategy is written in the format and reads back the same`() {
        for (strategy in builtInStrategies) assertEquals(strategy, StrategyJson.read(StrategyJson.write(strategy)))
    }

    @Test
    fun `the matching window is written as business days`() {
        val strategy = csvStrategy(listOf("Amount"), "[]", """, "settings": { "matchingWindow": 5 }""")
        assertEquals(5, strategy.settings.matchingWindow)
        assertEquals(strategy, StrategyJson.read(StrategyJson.write(strategy)))
    }

    @Test
    fun `an unknown field is refused and says where it is`() {
        assertEquals(
            listOf("rules[0].then: there is no field called \"descripton\""),
            problems(listOf("Amount"), """[{ "then": { "descripton": "x" } }]"""),
        )
    }

    @Test
    fun `a value that isn't text is refused`() {
        val problems = problems(listOf("Amount"), """[{ "then": { "description": 5 } }]""")
        assertEquals("A value is written in quotes: 5", problems.single())
    }

    @Test
    fun `a column the file can't have is refused`() {
        assertEquals(
            listOf("rules[0].then.description: the file has no column \"Note\""),
            problems(listOf("Amount"), """[{ "then": { "description": "{Note}" } }]"""),
        )
    }

    @Test
    fun `a column the file may leave out and a value a rule sets can be read`() {
        StrategyJson.read(
            """{ "name": "Test", "recognise": { "kind": "csv", "columns": ["Amount"], "optional": ["Note"] },
                 "rules": [{ "then": { "set": { "Kind": "card" } } }, { "then": { "description": "{Kind} {Note} {@file}" } }] }""",
        )
    }

    @Test
    fun `an invalid pattern is refused`() {
        val problems =
            problems(listOf("Amount"), """[{ "if": [{ "value": "{Amount}", "matches": "(" }], "then": { "description": "x" } }]""")
        assertEquals(1, problems.size)
        assertEquals(true, problems.single().startsWith("rules[0].if[0].matches: \"(\" isn't a valid pattern"))
    }

    @Test
    fun `a time format that isn't one is refused`() {
        assertEquals(
            listOf("rules[0].then.time.formats: \"dd/QQ/yyyy\" has the letter 'Q', which a date format can't have"),
            problems(listOf("Date"), """[{ "then": { "time": { "read": "{Date}", "formats": ["dd/QQ/yyyy"] } } }]"""),
        )
    }

    @Test
    fun `a time needs its formats`() {
        assertEquals(
            listOf("""rules[0].then.time: a time needs its formats: { "read": …, "formats": [ … ] }"""),
            problems(listOf("Date"), """[{ "then": { "time": "{Date}" } }]"""),
        )
    }

    @Test
    fun `a line that no rule says what it is is refused`() {
        assertEquals(
            listOf("lines.own: no rule says what the line is"),
            problems(listOf("Amount"), """[{ "then": { "lines": { "own": { "amount": "{Amount}" } } } }]"""),
        )
    }

    @Test
    fun `a fee of a line that doesn't exist is refused`() {
        assertEquals(
            listOf("lines.fee.feeOf: there is no line called \"own\""),
            problems(listOf("Amount"), """[{ "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": "{Amount}" } } } }]"""),
        )
    }

    @Test
    fun `a file kind says what recognises it`() {
        assertEquals(
            listOf("recognise.columns: a CSV file is recognised by its columns"),
            problems("""{ "name": "A", "recognise": { "kind": "csv" } }"""),
        )
        assertEquals(
            listOf("recognise.tables: a SQLite file is recognised by its tables"),
            problems("""{ "name": "A", "recognise": { "kind": "sqlite" }, "query": "SELECT 1" }"""),
        )
        assertEquals(
            listOf("query: only a SQLite file is read with a query"),
            problems("""{ "name": "A", "recognise": { "kind": "csv", "columns": ["A"] }, "query": "SELECT 1" }"""),
        )
    }

    @Test
    fun `a strategy has a name`() {
        assertEquals(listOf("The strategy has no name"), problems("""{ "name": " ", "recognise": { "kind": "csv", "columns": ["A"] } }"""))
    }

    @Test
    fun `every problem is reported at once`() {
        val problems =
            problems(
                listOf("Amount"),
                """[{ "then": { "description": "{Note}", "attributes": { "A": "{Other}" }, "record": { "key": "{Amount}", "within": 0 } } }]""",
            )
        assertEquals(3, problems.size)
    }
}
