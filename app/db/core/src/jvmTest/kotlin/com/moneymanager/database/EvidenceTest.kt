package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.MoneyManagerDatabase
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
                val database = MoneyManagerDatabase(driver)
                val queries = database.ledgerQueries
                val mark = queries.mark().awaitAsOne()
                queries.insertSource("2026-12-01T00:00:00Z")
                val source = queries.lastId().awaitAsOne()
                queries.insertFile(source, "transfer.csv", "transfer")
                database.filesQueries.insertBlob(source, byteArrayOf(1))
                database.filesQueries.insertSheet(source, 0, "Transfer")
                database.filesQueries.insertColumn(source, 0, 2, "Debit")
                database.filesQueries.insertColumn(source, 0, 3, "Credit")
                queries.insertRow(source, 0, 1)
                queries.insertRow(source, 0, 2)
                queries.insertCell(source, 0, 1, 2, "-25.00")
                queries.insertCell(source, 0, 1, 3, "25.00")
                queries.insertRecord(source, "2026-12-01", "Transfer")
                val record = queries.lastId().awaitAsOne()

                queries.insertLine(record, source, 0, "OWN", "Monzo", "GBP", "-25.00")
                val debit = queries.lastId().awaitAsOne()
                queries.insertLine(record, source, 1, "CLAIMED", "Marcus", "GBP", "25.00")
                val credit = queries.lastId().awaitAsOne()
                queries.insertLine(record, source, 2, "CLAIMED", "Marcus", "GBP", "0")
                val literal = queries.lastId().awaitAsOne()

                queries.linkRow(debit, source, 0, 1)
                queries.linkRow(credit, source, 0, 1)
                queries.linkRow(literal, source, 0, 2)
                queries.linkCell(debit, source, 0, 1, 2)
                queries.linkCell(credit, source, 0, 1, 3)

                assertEquals(2L, queries.lineCells(debit).awaitAsOne().column_number)
                assertEquals(3L, queries.lineCells(credit).awaitAsOne().column_number)
                assertTrue(queries.lineCells(literal).awaitAsList().isEmpty())
                assertEquals(2L, queries.lineRows(literal).awaitAsOne().row_number)
                assertEquals(listOf(1L, 2L), queries.importedRows(source).awaitAsList().map { it.row_number })
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
                queries.renewMark()
                assertNotEquals(mark, queries.mark().awaitAsOne())
            }
        }
}
