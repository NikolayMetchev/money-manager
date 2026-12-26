package com.moneymanager.core.strategy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ProblemsTest {
    private fun found(text: String) = assertFailsWith<StrategyException> { StrategyJson.read(text) }.found

    @Test
    fun `a problem has the path of its field apart from the rule's name`() {
        val problem =
            found(
                """{ "name": "T", "recognise": { "kind": "csv", "columns": ["A"] },
                     "rules": [{ "name": "Fees", "then": { "description": "{B}" } }] }""",
            ).single()

        assertEquals("rules[0].then.description", problem.path)
        assertEquals("Fees", problem.rule)
        assertEquals("the file has no column \"B\"", problem.message)
        assertEquals("""rules[0] ("Fees").then.description: the file has no column "B"""", problem.toString())
    }

    @Test
    fun `an unknown field has the path of what holds it`() {
        val problem = found("""{ "name": "T", "rules": [{ "then": { "newer": 1 } }] }""").single()

        assertEquals("rules[0].then", problem.path)
    }

    @Test
    fun `text that is no JSON has its line`() {
        val problem =
            found(
                """
                {
                  "name": "T",
                  oops
                }
                """.trimIndent(),
            ).single()

        assertEquals(3, problem.line)
    }
}
