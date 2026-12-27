package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.test.database.insertTestChange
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
                val ledger = database.ledgerQueries
                val orders = database.ordersQueries
                val entities = database.entitiesQueries
                database.matchingEvidenceQueries.insertIdentifierType("Exchange order")
                orders.insertOrderByNumber("8841", "Exchange order")
                val order = orders.orderByNumber("Exchange order", "8841").awaitAsOne()
                orders.insertOrderByNumber("8841", "Exchange order")
                assertEquals(order, orders.orderByNumber("Exchange order", "8841").awaitAsOne())

                suspend fun report(
                    date: String,
                    state: String,
                ): Long {
                    ledger.insertSource(date)
                    val source = ledger.lastId().awaitAsOne()
                    entities.insertEntityRecord(source, "ACCOUNT")
                    val account = ledger.lastId().awaitAsOne()
                    entities.insertEntityRecord(source, "ASSET")
                    val asset = ledger.lastId().awaitAsOne()
                    entities.insertEntityRecord(source, "ASSET")
                    val against = ledger.lastId().awaitAsOne()
                    orders.insertOrderRecord(source, order, account, 1, "BUY", asset, against, state)
                    val record = ledger.lastId().awaitAsOne()
                    orders.insertQuantity(record, "ASSET", "1000000000000000000")
                    orders.insertLimit(record, "25000000000000000000")
                    ledger.insertFile(source, "orders.csv", state)
                    database.filesQueries.insertBlob(source, byteArrayOf(1))
                    database.filesQueries.insertSheet(source, 0, "Orders")
                    database.filesQueries.insertColumn(source, 0, 0, "Status")
                    ledger.insertRow(source, 0, 1)
                    ledger.insertCell(source, 0, 1, 0, state)
                    orders.linkOrderCell(record, source, 0, 1, 0)
                    return source
                }
                val newest = report("2026-12-02T00:00:00Z", "FILLED")
                val oldest = report("2026-12-01T00:00:00Z", "OPEN")
                val current = orders.currentOrder(order).awaitAsOne()
                assertEquals("FILLED", current.state)
                assertEquals("1000000000000000000", current.amount)
                assertEquals("FILLED", orders.orderCells(current.id).awaitAsOne().cell_value)
                assertFails { orders.linkOrderCell(current.id, oldest, 0, 1, 0) }
                assertEquals(2, orders.recordsForOrder(order).awaitAsList().size)
                assertTrue(ledger.allLegs().awaitAsList().isEmpty())

                val change = database.insertTestChange("2026-12-03T00:00:00Z")
                database.sourceLifecycleQueries.removeSource(newest, change)
                assertEquals("OPEN", orders.currentOrder(order).awaitAsOne().state)
                database.sourceLifecycleQueries.restoreSource(newest)
                assertEquals("FILLED", orders.currentOrder(order).awaitAsOne().state)
                database.eraseSourceWithHistory(newest, change)
                database.eraseSourceWithHistory(oldest, change)
                assertNull(orders.orderByNumber("Exchange order", "8841").awaitAsOneOrNull())
                assertNoProblems(database.integrityProblems())
            }
        }
}
