package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.writer.write
import com.moneymanager.importer.eraseSourceWithHistory
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OrdersTest {
    @Test
    fun `unfilled orders persist and newer reports win until their source is removed`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledgerReads = database.read.ledgerQueries
                val testLedgerReads = database.testReads.ledgerReadsQueries
                val ledgerWrites = database.write.ledgerQueries
                val ordersReads = database.read.ordersQueries
                val testOrdersReads = database.testReads.sourceReadsQueries
                val ordersWrites = database.write.ordersQueries
                val entities = database.write.entitiesQueries
                database.write.matchingEvidenceQueries.insertIdentifierType("Exchange order")
                ordersWrites.insertOrderByNumber("8841", "Exchange order")
                val order = ordersReads.orderByNumber("Exchange order", "8841").awaitAsOne()
                ordersWrites.insertOrderByNumber("8841", "Exchange order")
                assertEquals(order, ordersReads.orderByNumber("Exchange order", "8841").awaitAsOne())

                suspend fun report(
                    date: String,
                    state: String,
                ): Long {
                    ledgerWrites.insertSource(date)
                    val source = ledgerReads.lastId().awaitAsOne()
                    entities.insertEntityRecord(source, "ACCOUNT")
                    val account = ledgerReads.lastId().awaitAsOne()
                    entities.insertEntityRecord(source, "ASSET")
                    val asset = ledgerReads.lastId().awaitAsOne()
                    entities.insertEntityRecord(source, "ASSET")
                    val against = ledgerReads.lastId().awaitAsOne()
                    ordersWrites.insertOrderRecord(source, order, account, 1, "BUY", asset, against, state)
                    val record = ledgerReads.lastId().awaitAsOne()
                    ordersWrites.insertQuantity(record, "ASSET", "1000000000000000000")
                    ordersWrites.insertLimit(record, "25000000000000000000")
                    ledgerWrites.insertFile(source, "orders.csv", state)
                    database.write.filesQueries.insertBlob(source, byteArrayOf(1))
                    database.write.filesQueries.insertSheet(source, 0, "Orders")
                    database.write.filesQueries.insertColumn(source, 0, 0, "Status")
                    ledgerWrites.insertRow(source, 0, 1)
                    ledgerWrites.insertCell(source, 0, 1, 0, state)
                    ordersWrites.linkOrderCell(record, source, 0, 1, 0)
                    return source
                }
                val newest = report("2026-12-02T00:00:00Z", "FILLED")
                val oldest = report("2026-12-01T00:00:00Z", "OPEN")
                val current = testOrdersReads.currentOrder(order).awaitAsOne()
                assertEquals("FILLED", current.state)
                assertEquals("1000000000000000000", current.amount)
                assertEquals("FILLED", testOrdersReads.orderCells(current.id).awaitAsOne().cell_value)
                assertFails { ordersWrites.linkOrderCell(current.id, oldest, 0, 1, 0) }
                assertEquals(2, testOrdersReads.recordsForOrder(order).awaitAsList().size)
                assertTrue(testLedgerReads.allLegs().awaitAsList().isEmpty())

                val change = database.insertTestChange("2026-12-03T00:00:00Z")
                database.write.sourceLifecycleQueries.removeSource(newest, change)
                assertEquals("OPEN", testOrdersReads.currentOrder(order).awaitAsOne().state)
                database.write.sourceLifecycleQueries.restoreSource(newest)
                assertEquals("FILLED", testOrdersReads.currentOrder(order).awaitAsOne().state)
                database.eraseSourceWithHistory(newest, change)
                database.eraseSourceWithHistory(oldest, change)
                assertNull(ordersReads.orderByNumber("Exchange order", "8841").awaitAsOneOrNull())
                assertNoProblems(database.integrityProblems())
            }
        }
}
