package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.withInMemoryLedger
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoidDecisionTest {
    @Test
    fun `voiding a record withdraws its legs and keeps the source evidence`() =
        runTest {
            withInMemoryLedger { database ->
                val file = file("Monzo", "Marcus", "-25")
                assertTrue(database.importFiles(ImportRequest(listOf(file), TIME)))
                val record =
                    database.ledgerQueries
                        .matchedRecords()
                        .awaitAsOne()
                        .record_id
                database.voidRecord(record, "Declined", TIME)
                assertEquals(listOf(record), database.decisionsQueries.voidedRecords().awaitAsList())
                assertTrue(
                    database.ledgerQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertEquals(listOf("Monzo"), database.ledgerQueries.knownFiles().awaitAsList())
                assertTrue(database.integrityProblems().isEmpty())
            }
        }
}
