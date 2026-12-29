package com.moneymanager.session

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerLockedException
import com.moneymanager.database.writer.write
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.MATCHING_RULES
import com.moneymanager.importer.RulesOpening
import com.moneymanager.importer.openForWriting
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
import com.moneymanager.test.di.importRulesTestFile
import com.moneymanager.test.di.seedRulesReview
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.time.Instant

class RulesReviewTest {
    @Test
    fun `a session reviews older rules before importing another file`() =
        runTest {
            val files = testLedgers()
            val file = files.location
            val store = files.store
            val databases = Databases(store, MapSettings(), rules = RulesCheck(backgroundScope, { stamp }, "2.3.0"))
            try {
                store.open(file).use { it.database.seedRulesReview() }

                val ledger = databases.open(file)
                databases.finishRulesCheck(ledger)
                val review = assertNotNull(databases.rulesReview.value)
                assertEquals(1, review.report.transactionsMade.size)
                assertEquals(REVIEW_RULES, ledger.writeLock)
                assertEquals(
                    emptyList(),
                    ledger.database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList(),
                )

                assertEquals(RequestStatus.REFUSED, ledger.database.importRulesTestFile("Savings", 2))

                ledger.lockWrites("The cloud copy is newer.")
                assertFailsWith<LedgerLockedException> { databases.acceptRules(review) }
                ledger.unlockWrites()
                assertEquals(REVIEW_RULES, ledger.writeLock)

                databases.acceptRules(review)
                assertNull(databases.rulesReview.value)
                assertNull(ledger.writeLock)
                assertEquals(RequestStatus.SAVED, ledger.database.importRulesTestFile("Savings", 2))

                databases.close()
                assertNull(databases.open(file).writeLock)
                assertNull(databases.rulesReview.value)
            } finally {
                databases.close()
                files.delete()
            }
        }

    @Test
    fun `a session opens a ledger with newer rules read-only`() =
        runTest {
            val files = testLedgers()
            val file = files.location
            val store = files.store
            val databases = Databases(store, MapSettings(), rules = RulesCheck(backgroundScope, { stamp }, "2.3.0"))
            try {
                store.open(file).use { ledger ->
                    assertEquals(RequestStatus.SAVED, ledger.database.importRulesTestFile("Bank", 1))
                    assertEquals(RulesOpening.Ready, ledger.database.openForWriting("9.0.0", stamp, MATCHING_RULES + 1))
                }

                val ledger = databases.open(file)
                assertEquals(UPDATE_APP, ledger.writeLock)
                assertNull(databases.rulesReview.value)
                ledger.unlockWrites()
                assertEquals(UPDATE_APP, ledger.writeLock)
            } finally {
                databases.close()
                files.delete()
            }
        }

    @Test
    fun `a deferred check refreshes a stale review after the cloud lock clears`() =
        runTest {
            val files = testLedgers()
            val hooks =
                object : DatabaseHooks {
                    override suspend fun afterOpening(ledger: Ledger) {
                        ledger.lockWrites("The cloud copy is newer.")
                    }
                }
            val databases = Databases(files.store, MapSettings(), hooks, RulesCheck(backgroundScope, { stamp }))
            try {
                files.store.open(files.location).use { it.database.seedRulesReview() }
                val ledger = databases.open(files.location)
                assertNull(databases.rulesReview.value)
                ledger.unlockWrites()
                val review = databases.rulesReview.filterNotNull().first()

                files.store.open(files.location).use {
                    it.database.write.ledgerQueries
                        .renewMark()
                }
                assertFailsWith<IllegalStateException> { databases.acceptRules(review) }
                val updated = assertNotNull(databases.rulesReview.value)
                assertNotSame(review, updated)
                databases.acceptRules(review)
                assertEquals(REVIEW_RULES, ledger.writeLock)
                databases.acceptRules(updated)
                assertNull(ledger.writeLock)
            } finally {
                databases.close()
                files.delete()
            }
        }

    private companion object {
        val stamp = Instant.parse("2026-12-29T00:00:00Z").onTestDevice()
    }
}
