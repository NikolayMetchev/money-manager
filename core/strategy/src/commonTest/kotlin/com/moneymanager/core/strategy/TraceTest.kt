package com.moneymanager.core.strategy

import com.moneymanager.core.model.SourceRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TraceTest {
    private val strategy =
        csvStrategy(
            listOf("Type", "Amount", "Name"),
            """[
              { "if": [{ "value": "{Type}", "is": "PENDING" }], "then": { "skip": "Not settled" } },
              { "if": [{ "value": "{Type}", "is": "FEE" }],
                "then": { "description": "Charge", "lines": { "other": { "is": "fee", "feeOf": "own" } } } },
              { "then": { "time": { "read": "2026-06-30", "formats": ["iso"] }, "description": "{Name}",
                          "set": { "shop": "{Name}" }, $PAYMENT } }
            ]""",
        )

    private fun read(vararg rows: List<String>) =
        strategy.read(
            rows.mapIndexed { index, values -> TableRow(listOf("Type", "Amount", "Name"), values, SourceRow(0, index + 1)) },
            traced = true,
        )

    @Test
    fun `each part says which rule gave it and which came too late`() {
        val output = read(listOf("PENDING", "-8.00", "Shop"), listOf("FEE", "-5.00", "Shop"))
        val trace = checkNotNull(output.trace)

        assertEquals(0, trace.rows[0].skippedBy)
        val fee = trace.rows[1]
        assertEquals(listOf(1, 2), fee.applied)
        assertEquals(1, fee.parts["description"])
        assertEquals(1, fee.parts["lines.other.is"])
        assertEquals(2, fee.parts["lines.own.amount"])
        assertEquals(2, fee.parts["set.shop"])
        assertEquals(setOf("description", "lines.other.is"), fee.alreadySaid[2])
        val record = trace.records.single()
        assertEquals(listOf(1), record.rows)
        assertEquals(
            output.records
                .single()
                .lines.size,
            record.lines.size,
        )
        assertEquals(listOf("own"), record.workedOut["other"], "the fee's amount was worked out from the payment's")
    }

    @Test
    fun `a reading that is not asked keeps no trace`() {
        assertNull(strategy.readRows(listOf("PAYMENT", "-5.00", "Shop")).trace)
    }

    @Test
    fun `text rules say which lines they caught and where they read`() {
        val strategy =
            StrategyJson.read(
                """{ "name": "Card", "recognise": { "kind": "pdf", "columns": ["payee"] },
                     "text": [{ "then": { "capture": "^(?<day>\\d\\d)  (?<payee>.+?)  +(?<amount>[0-9.]+)$", "row": "new" } }],
                     "rules": [] }""",
            )
        val lines =
            listOf("EXAMPLE CARD", "02  CORNER SHOP     8.40").mapIndexed { index, text ->
                TextLine(text, 1, index + 1, SourceRow(0, index))
            }
        val traced = mutableListOf<LineTrace>()

        strategy.madeFromText(lines, traced = traced)

        assertTrue(traced[0].applied.isEmpty())
        assertEquals(listOf(0), traced[1].applied)
        val payee = traced[1].captured.single { it.name == "payee" }
        assertEquals("CORNER SHOP", traced[1].line.text.substring(checkNotNull(payee.span)))
    }
}
