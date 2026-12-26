package com.moneymanager.compose.filepicker

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class SavedFileTest {
    @Test
    fun keepsItsNameAndBytesAsTheyAre() {
        val file = SavedFile("a.csv", byteArrayOf(0, -1, 10))

        assertEquals("a.csv", file.name)
        assertContentEquals(byteArrayOf(0, -1, 10), file.bytes)
    }
}
