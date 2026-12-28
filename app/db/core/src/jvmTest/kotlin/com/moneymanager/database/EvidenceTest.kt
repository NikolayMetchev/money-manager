package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class EvidenceTest {
    @Test
    fun `two amounts on one row keep their own cells and a literal still opens its row`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val reads = database.read.ledgerQueries
                val testReads = database.testReads.ledgerReadsQueries
                val writes = database.write.ledgerQueries
                val mark = reads.mark().awaitAsOne()
                writes.insertSource("2026-12-01T00:00:00Z")
                val source = reads.lastId().awaitAsOne()
                writes.insertFile(source, "transfer.csv", "transfer")
                database.write.filesQueries.insertBlob(source, byteArrayOf(1))
                database.write.filesQueries.insertSheet(source, 0, "Transfer")
                database.write.filesQueries.insertColumn(source, 0, 2, "Debit")
                database.write.filesQueries.insertColumn(source, 0, 3, "Credit")
                writes.insertRow(source, 0, 1)
                writes.insertRow(source, 0, 2)
                writes.insertCell(source, 0, 1, 2, "-25.00")
                writes.insertCell(source, 0, 1, 3, "25.00")
                writes.insertRecord(source, "2026-12-01", "Transfer")
                val record = reads.lastId().awaitAsOne()

                writes.insertLine(record, source, 0, "OWN", "Monzo", "GBP", "-25.00")
                val debit = reads.lastId().awaitAsOne()
                writes.insertLine(record, source, 1, "CLAIMED", "Marcus", "GBP", "25.00")
                val credit = reads.lastId().awaitAsOne()
                writes.insertLine(record, source, 2, "CLAIMED", "Marcus", "GBP", "0")
                val literal = reads.lastId().awaitAsOne()

                writes.linkRow(debit, source, 0, 1)
                writes.linkRow(credit, source, 0, 1)
                writes.linkRow(literal, source, 0, 2)
                writes.linkCell(debit, source, 0, 1, 2)
                writes.linkCell(credit, source, 0, 1, 3)

                assertEquals(2L, reads.lineCells(debit).awaitAsOne().column_number)
                assertEquals(3L, reads.lineCells(credit).awaitAsOne().column_number)
                assertTrue(reads.lineCells(literal).awaitAsList().isEmpty())
                assertEquals(2L, reads.lineRows(literal).awaitAsOne().row_number)
                assertEquals(listOf(1L, 2L), testReads.importedRows(source).awaitAsList().map { it.row_number })
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
                writes.renewMark()
                assertNotEquals(mark, reads.mark().awaitAsOne())
            }
        }
}
