package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.importer.completeSetup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LedgerReadCacheTest {
    @Test
    fun `concurrent readers share a load while a write commits`() =
        runTest {
            val directory = createTempDirectory().toFile()
            try {
                withFileLedger(Path(directory.path, "ledger.db")) { database ->
                    val readKey = LedgerReadKey<String>()
                    val started = CompletableDeferred<String>()
                    val resume = CountDownLatch(1)
                    val before =
                        async {
                            database.cachedRead(readKey) {
                                val mark =
                                    database.read.ledgerQueries
                                        .mark()
                                        .awaitAsOne()
                                started.complete(mark)
                                assertTrue(resume.await(15, TimeUnit.SECONDS))
                                assertEquals(
                                    mark,
                                    database.read.ledgerQueries
                                        .mark()
                                        .awaitAsOne(),
                                )
                                mark
                            }
                        }

                    val oldMark = started.await()
                    val reading = CompletableDeferred<Unit>()
                    val concurrent =
                        async {
                            database.transactionWithResult {
                                assertEquals(
                                    oldMark,
                                    database.read.ledgerQueries
                                        .mark()
                                        .awaitAsOne(),
                                )
                                reading.complete(Unit)
                                database.cachedRead(readKey) { error("Concurrent read already cached") }
                            }
                        }
                    try {
                        reading.await()
                        database.completeSetup()
                    } finally {
                        resume.countDown()
                    }

                    assertEquals(oldMark, before.await())
                    assertEquals(oldMark, concurrent.await())
                    val after =
                        database.cachedReadWithPrevious(readKey) { previous ->
                            assertEquals(oldMark, previous)
                            database.read.ledgerQueries
                                .mark()
                                .awaitAsOne()
                        }
                    assertNotEquals(oldMark, after)
                    assertEquals(after, database.cachedRead(readKey) { error("Read already cached") })
                }
            } finally {
                directory.deleteRecursively()
            }
        }
}
