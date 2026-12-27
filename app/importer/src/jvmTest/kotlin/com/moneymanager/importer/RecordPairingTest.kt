package com.moneymanager.importer

import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.pairRecords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecordPairingTest {
    @Test
    fun `a shifted PDF uses identifiers before amounts`() {
        val first = record(1, 1, "first")
        val second = record(2, 2, "second")
        val incoming = listOf(record(0, 1, "second"), record(0, 2, "first"))
        assertEquals(mapOf(0 to 2L, 1 to 1L), pairRecords(listOf(first, second), incoming, false, emptySet()))
    }

    @Test
    fun `a corrected description keeps the record at the same row`() {
        val stored = record(1, 1, null)
        val incoming = stored.copy(id = 0, description = "Different description")
        assertEquals(mapOf(0 to 1L), pairRecords(listOf(stored), listOf(incoming), true, setOf(1)))
    }

    @Test
    fun `repeated amounts with decisions wait for review`() {
        val saved = listOf(record(1, 1, null), record(2, 2, null))
        val incoming = listOf(record(0, 3, null), record(0, 4, null))
        assertTrue(pairRecords(saved, incoming, false, setOf(1)).isEmpty())
        assertEquals(mapOf(0 to 1L, 1 to 2L), pairRecords(saved, incoming, false, emptySet()))
    }

    private fun record(
        id: Long,
        row: Int,
        identifier: String?,
    ): Record {
        val record = recognise(file("Monzo", "Marcus", "-25")).single()
        return record.copy(
            id = id,
            identifiers = identifier?.let { setOf(TransactionIdentifier("Reference", it)) }.orEmpty(),
            lines = record.lines.map { it.copy(rows = setOf(SourceRow(0, row))) },
        )
    }
}
