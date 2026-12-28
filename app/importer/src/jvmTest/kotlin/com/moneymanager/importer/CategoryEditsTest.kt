package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.database.writer.write
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CategoryEditsTest {
    @Test
    fun `category tree changes and refund inheritance preserve history and balances`() =
        runTest {
            withInMemoryLedger { database ->
                val ledger = database.read.ledgerQueries
                val testLedger = database.testReads.ledgerReadsQueries
                val categoriesReads = database.read.categoriesQueries
                val testCategoriesReads = database.testReads.entityReadsQueries
                val categoriesWrites = database.write.categoriesQueries
                val groceriesRoot = database.createCategory("Food", null, TIME)
                val groceries = database.createCategory("Groceries", groceriesRoot, TIME)
                val travel = database.createCategory("Travel", null, TIME)
                assertFails { database.createCategory("groceries", groceriesRoot, TIME) }
                assertFails { database.editCategory(groceriesRoot, "Food", groceries, TIME) }

                assertTrue(
                    database.applyRequest(ImportRequest(listOf(file("Bank", "Shop", "-25"), file("Shop", "Bank", "25")), TIME)).changed,
                )
                val purchase =
                    ledger
                        .matchedRecords()
                        .awaitAsList()
                        .first()
                        .transaction_id
                val purchaseRecords = ledger.transactionRecords(purchase).awaitAsList()
                assertEquals(2, purchaseRecords.size)
                val identifier = database.write.matchingEvidenceQueries
                identifier.insertIdentifierType("Receipt")
                for (record in purchaseRecords) identifier.saveIdentifier(record.id, "receipt-1", "Receipt")
                database.categorise(listOf(database.recordIn(purchase)), groceries, TIME)
                assertEquals(groceries, categoriesReads.categoryOfTransaction(purchase).awaitAsOne())

                assertTrue(database.applyRequest(ImportRequest(listOf(file("Other bank", "Shop", "10")), TIME)).changed)
                val refund =
                    ledger
                        .matchedRecords()
                        .awaitAsList()
                        .map { it.transaction_id }
                        .distinct()
                        .single { it != purchase }
                val refundRecord = ledger.transactionRecords(refund).awaitAsOne().id
                categoriesWrites.saveRefundIdentifierByName(refundRecord, "receipt-1", "Receipt")
                assertEquals(purchase, categoriesReads.purchaseTransaction(refund).awaitAsOne().purchase_id)
                assertEquals(groceries, categoriesReads.categoryOfTransaction(refund).awaitAsOne())
                val amounts = testLedger.allLegs().awaitAsList()

                // An explicit category or an explicit none overrides purchase inheritance.
                database.categorise(listOf(database.recordIn(refund)), travel, TIME)
                assertEquals(travel, categoriesReads.categoryOfTransaction(refund).awaitAsOne())
                database.categorise(listOf(database.recordIn(refund)), null, TIME)
                assertNull(categoriesReads.categoryOfTransaction(refund).awaitAsOneOrNull())

                database.editCategory(groceriesRoot, "Food and drink", null, TIME)
                assertTrue(
                    testCategoriesReads
                        .categoryVersions(groceries)
                        .awaitAsList()
                        .last()
                        .content
                        .contains("Food"),
                )
                assertEquals(
                    listOf("Groceries", "Food and drink"),
                    categoriesReads.categoryAncestors(groceries).awaitAsList().map { it.name },
                )
                val removal = database.removeCategory(groceries, travel, TIME)
                assertNull(categoriesReads.categoryById(groceries).awaitAsOneOrNull())
                assertEquals(travel, categoriesReads.categoryOfTransaction(purchase).awaitAsOne())
                database.save(database.undoRequest(removal, TIME))
                assertEquals(groceries, categoriesReads.categoryOfTransaction(purchase).awaitAsOne())
                assertEquals(amounts, testLedger.allLegs().awaitAsList())
                assertTrue(database.integrityProblems().isEmpty())
            }
        }
}
