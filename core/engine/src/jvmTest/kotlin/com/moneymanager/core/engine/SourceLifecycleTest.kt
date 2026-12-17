package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.withInMemoryLedger
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceLifecycleTest {
    @Test
    fun `a file can be removed restored and erased from stored records`() =
        runTest {
            withInMemoryLedger { database ->
                val file = file("Monzo", "Marcus", "-25")
                val key = file.batch.source
                assertTrue(database.importFiles(ImportRequest(listOf(file), TIME)))
                val original = database.ledgerQueries.allLegs().awaitAsList()
                assertTrue(database.changeFileSource(key, SourceChange.REMOVE, TIME))
                assertFalse(database.changeFileSource(key, SourceChange.REMOVE, TIME))
                assertTrue(
                    database.ledgerQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(database.changeFileSource(key, SourceChange.RESTORE, TIME))
                assertEquals(original, database.ledgerQueries.allLegs().awaitAsList())
                assertTrue(database.changeFileSource(key, SourceChange.ERASE, TIME))
                assertFalse(database.changeFileSource(key, SourceChange.RESTORE, TIME))
                assertTrue(
                    database.ledgerQueries
                        .knownFiles()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.ledgerQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
            }
        }
}
