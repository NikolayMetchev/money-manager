package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.withInMemoryLedger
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
                val match = database.ledgerQueries.matchedRecords().awaitAsOne()
                val decision = database.voidRecord(match.record_id, "Declined", TIME)
                val voided = database.ledgerQueries.transaction(match.transaction_id).awaitAsOne()
                assertEquals("Declined", voided.void_reason)
                assertEquals(
                    2,
                    database.ledgerQueries
                        .allLegs()
                        .awaitAsList()
                        .size,
                )
                assertTrue(
                    database.ledgerQueries
                        .allCountedLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertEquals(listOf("Monzo"), database.ledgerQueries.knownFiles().awaitAsList())
                assertTrue(database.integrityProblems().isEmpty())
                database.withdrawDecision(decision, TIME)
                assertNull(
                    database.ledgerQueries
                        .transaction(match.transaction_id)
                        .awaitAsOne()
                        .void_reason,
                )
                assertEquals(
                    2,
                    database.ledgerQueries
                        .allCountedLegs()
                        .awaitAsList()
                        .size,
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }
}
