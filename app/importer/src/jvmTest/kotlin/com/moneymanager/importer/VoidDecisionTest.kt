package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoidDecisionTest {
    @Test
    fun `voiding a record keeps its transaction but counts nothing and withdrawing it counts again`() =
        runTest {
            withInMemoryLedger { database ->
                val file = file("Monzo", "Marcus", "-25")
                assertTrue(database.applyRequest(ImportRequest(listOf(file), TIME)).changed)
                val match =
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsOne()
                val decision = database.voidRecord(match.record_id, "Declined", TIME)
                val voided =
                    database.read.ledgerQueries
                        .transaction(match.transaction_id)
                        .awaitAsOne()
                assertEquals("Declined", voided.void_reason)
                assertEquals(
                    2,
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .size,
                )
                assertTrue(
                    database.testReads.ledgerReadsQueries
                        .allCountedLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertEquals(
                    listOf("Monzo"),
                    database.testReads.ledgerReadsQueries
                        .knownFiles()
                        .awaitAsList(),
                )
                assertTrue(database.integrityProblems().isEmpty())
                database.withdrawDecision(decision, TIME)
                assertNull(
                    database.read.ledgerQueries
                        .transaction(match.transaction_id)
                        .awaitAsOne()
                        .void_reason,
                )
                assertEquals(
                    2,
                    database.testReads.ledgerReadsQueries
                        .allCountedLegs()
                        .awaitAsList()
                        .size,
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }
}
