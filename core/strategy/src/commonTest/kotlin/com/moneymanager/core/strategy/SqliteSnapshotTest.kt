package com.moneymanager.core.strategy

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SqliteSnapshotTest {
    @Test
    fun `rational quantities keep eighteen decimal places and round half even`() {
        assertEquals("1.000000000000000001", decimalRatio("1000000000000000001", "1000000000000000000"))
        assertEquals("0.333333333333333333", decimalRatio("1", "3"))
        assertEquals("0", decimalRatio("1", "2000000000000000000"))
        assertEquals("-0.000000000000000002", decimalRatio("-3", "2000000000000000000"))
        assertEquals("0.25", decimalRatio("0.5", "2"))
        assertEquals(null, decimalRatio(null, "2"))
    }

    @Test
    fun `Android scalar projection preserves nested expressions and quoted text`() {
        assertEquals(
            "SELECT 'decimal_ratio(x,y)', decimal_ratio((coalesce(x, 0)) || '/' || ( y))",
            androidRatio("SELECT 'decimal_ratio(x,y)', decimal_ratio(coalesce(x, 0), y)"),
        )
    }
}

/** A two-page SQLite database made with SQLite: one entries table and one row. */
internal fun originalDatabase(): ByteArray =
    Base64.decode(
        "U1FMaXRlIGZvcm1hdCAzAAIAAQEAQCAgAAAAAAAAAAIAAAAAAAAAAAAAAAEAAAAEAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA0AAAABAboAAboAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAEQBBhcbGwFh" +
            "dGFibGVlbnRyaWVzZW50cmllcwJDUkVBVEUgVEFCTEUgZW50cmllcyAoaWQgVEVYVCwgdW5pdHMgVEVYVCkNAAAAAQHfAAHfAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAAAAB8BAx8zd2FsbGV0ImlkMTAwMDAwMDAwMDAwMDAwMDAwMQ==",
    )

internal suspend fun checkSnapshot(bytes: ByteArray) {
    checkNotNull(platformSqliteFiles()).open(bytes) { database ->
        assertEquals(listOf("entries"), database.tables())
        assertEquals(listOf(listOf("wallet\"id", "1000000000000000001")), database.rows("entries").rows)
        val projection = database.query("SELECT decimal_ratio(units, 1000000000000000000), decimal_ratio(NULL,1) FROM entries")
        assertEquals(listOf(listOf("1.000000000000000001", null)), projection.rows)
        assertFailsWith<IllegalArgumentException> { database.query("SELECT 1; DELETE FROM entries") }
        assertFailsWith<IllegalArgumentException> { database.query("WITH a AS (SELECT 1) DELETE FROM entries") }
        assertEquals(1, database.rows("entries").rows.size)
    }
}
