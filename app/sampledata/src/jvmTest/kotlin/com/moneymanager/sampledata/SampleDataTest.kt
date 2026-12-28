package com.moneymanager.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class SampleDataTest {
    @Test
    fun `every feature has an example and the database holds its rules`() =
        runTest {
            withInMemoryLedger { database ->
                val progress = mutableListOf<Progress>()
                generateSampleData(database, SampleSize.SMALL, SEED, NOW) { progress += it }
                val missing = FEATURE_CHECKS.filterNot { [_, check] -> database.check() }.map { it.first }
                assertEquals(emptyList(), missing)
                assertEquals(emptyList(), database.integrityProblems())
                assertEquals(1f, progress.last().fraction)
            }
        }

    @Test
    fun `the same seed gives the same ledger and another seed does not`() =
        runTest {
            val first = ledger(SEED, SampleSize.SMALL)
            assertEquals(first, ledger(SEED, SampleSize.SMALL))
            assertTrue(first != ledger(SEED + 1, SampleSize.SMALL))
        }

    @Test
    fun `a bigger size gives more transactions and they hold the rules`() =
        runTest {
            val small = ledger(SEED, SampleSize(0))
            val bigger = ledger(SEED, SampleSize(1_500))
            assertEquals(1_500, bigger.first.size - small.first.size)
        }

    private suspend fun ledger(
        seed: Int,
        size: SampleSize,
    ): Pair<List<Any>, List<Any>> {
        var result: Pair<List<Any>, List<Any>>? = null
        withInMemoryLedger { database: LedgerDatabase ->
            generateSampleData(database, size, seed, NOW)
            assertEquals(emptyList(), database.integrityProblems())
            result =
                database.read.reportQueries
                    .reportTransactions()
                    .awaitAsList() to
                database.read.reportQueries
                    .reportLegs()
                    .awaitAsList()
        }
        return checkNotNull(result)
    }

    private companion object {
        const val SEED = 1254
        val NOW = Instant.parse("2026-12-20T00:00:00Z")
    }
}
