package com.moneymanager.bazel.kmp.resources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ResourceJarTest {
    @Test
    fun laterEntryWins() {
        val got = entries(listOf("a.db=common/a.db", "b.csv=common/b.csv", "a.db=jvm/a.db"))

        assertEquals(mapOf("a.db" to "jvm/a.db", "b.csv" to "common/b.csv"), got)
        assertFailsWith<IllegalArgumentException> { entries(listOf("no-separator")) }
    }
}
