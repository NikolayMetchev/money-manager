package com.moneymanager.database

import kotlin.test.Test
import kotlin.test.assertEquals

class SourcePathTest {
    @Test
    fun `a file in a folder is named with the folder before it`() {
        assertEquals("/statements/bank/may.csv", sourcePath("/statements/", "bank/may.csv"))
        assertEquals("""C:\statements\bank\may.csv""", sourcePath("""C:\statements""", "bank/may.csv"))
    }

    @Test
    fun `the leaf of a location is the name of the file`() {
        assertEquals("may.csv", sourceFileName("/statements/bank/may.csv"))
        assertEquals("may.csv", sourceFileName("""C:\statements\may.csv"""))
        assertEquals("may.csv", sourceFileName("may.csv"))
        assertEquals("""a\b.csv""", sourceFileName("""/statements/a\b.csv"""))
    }
}
