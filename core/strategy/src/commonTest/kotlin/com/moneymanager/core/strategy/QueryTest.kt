package com.moneymanager.core.strategy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class QueryTest {
    @Test
    fun `a query is one SELECT`() {
        assertEquals("SELECT 1", oneSelect("SELECT 1;"))
        assertEquals("WITH x AS (SELECT 1) SELECT * FROM x", oneSelect("WITH x AS (SELECT 1) SELECT * FROM x"))
        assertEquals("-- why\n" + """select ';' AS "a;b" """, oneSelect("-- why\n" + """select ';' AS "a;b" ; ;"""))
        assertFailsWith<IllegalArgumentException> { oneSelect("SELECT 1; SELECT 2") }
        assertFailsWith<IllegalArgumentException> { oneSelect("DELETE FROM t") }
        assertFailsWith<IllegalArgumentException> { oneSelect("/* SELECT */ UPDATE t SET v = 1") }
    }

    @Test
    fun `a SQLite strategy's query must be one SELECT`() {
        val failure =
            assertFailsWith<StrategyException> {
                StrategyJson.read(
                    """{ "name": "Db", "recognise": { "kind": "sqlite", "tables": ["t"] }, "query": "DELETE FROM t",
                         "rules": [{ "then": { "description": "{v}" } }] }""",
                )
            }
        assertTrue("query: A query is one SELECT" in failure.message.orEmpty(), failure.message)
    }
}
