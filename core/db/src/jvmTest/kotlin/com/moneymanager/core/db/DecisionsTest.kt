package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DecisionsTest {
    @Test
    fun `a lost amount correction survives reopen and erasure clears review with either withdrawal state`() =
        runTest {
            for (withdrawBeforeErasure in listOf(false, true)) {
                val path = Path(SystemTemporaryDirectory, "mm-decision-${Random.nextLong().toULong()}.db")
                try {
                    val [source, change, decision] =
                        withCheckedFileLedger(path) { database ->
                            database.transactionWithResult {
                                val ledger = database.ledgerQueries
                                val decisions = database.decisionsQueries
                                ledger.insertSource("2026-12-01T00:00:00Z")
                                val source = ledger.lastId().awaitAsOne()
                                ledger.insertRecord(source, "2026-12-01", "Transfer")
                                val record = ledger.lastId().awaitAsOne()
                                ledger.insertLine(record, source, 0, "OWN", "Monzo", "GBP", "-25")
                                val line = ledger.lastId().awaitAsOne()
                                ledger.insertChange("2026-12-01T00:00:00Z")
                                val change = ledger.lastId().awaitAsOne()
                                decisions.insertDecision(change)
                                val decision = ledger.lastId().awaitAsOne()
                                decisions.correctAmount(decision, line, "-2400")
                                assertEquals(listOf(source), decisions.decisionSources(decision).awaitAsList())
                                assertEquals(listOf(decision), decisions.activeDecisions().awaitAsList())
                                database.dropCorrectedLine(line, change, RecordContext(record, "2026-12-01", "Coffee", emptyList()))
                                assertNoProblems(database.integrityProblems())
                                Triple(source, change, decision)
                            }
                        }
                    withCheckedFileLedger(path) { database ->
                        val decisions = database.decisionsQueries
                        val review = decisions.decisionsForReview().awaitAsOne()
                        assertEquals(decision, review.decision_id)
                        assertTrue(review.content.contains("-2400"))
                        assertTrue(review.content.contains("-25"))
                        assertTrue(decisions.activeDecisions().awaitAsList().isEmpty())
                        if (withdrawBeforeErasure) {
                            decisions.withdrawDecision(decision, change)
                            assertTrue(decisions.decisionsForReview().awaitAsList().isEmpty())
                        }
                        val erasure =
                            database.transactionWithResult {
                                database.ledgerQueries.insertChange("2026-12-02T00:00:00Z")
                                val erasure = database.ledgerQueries.lastId().awaitAsOne()
                                database.eraseSourceWithHistory(source, erasure)
                                erasure
                            }
                        assertTrue(decisions.storedDecision(decision).awaitAsOne())
                        assertEquals(if (withdrawBeforeErasure) change else erasure, decisions.withdrawalChange(decision).awaitAsOne())
                        assertTrue(decisions.activeDecisions().awaitAsList().isEmpty())
                        assertTrue(decisions.decisionsForReview().awaitAsList().isEmpty())
                        assertNoProblems(database.integrityProblems())
                    }
                } finally {
                    SystemFileSystem.delete(path, mustExist = false)
                }
            }
        }

    @Test
    fun `erasing a source withdraws an active correction and removes its target`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledger = database.ledgerQueries
                val decisions = database.decisionsQueries
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = ledger.lastId().awaitAsOne()
                ledger.insertRecord(source, "2026-12-01", "Payment")
                val record = ledger.lastId().awaitAsOne()
                ledger.insertLine(record, source, 0, "OWN", "Bank", "GBP", "-25")
                val line = ledger.lastId().awaitAsOne()
                ledger.insertChange("2026-12-01T00:00:00Z")
                val change = ledger.lastId().awaitAsOne()
                decisions.insertDecision(change)
                val decision = ledger.lastId().awaitAsOne()
                decisions.correctAmount(decision, line, "-24")
                assertEquals(listOf(decision), decisions.activeDecisions().awaitAsList())
                database.eraseSourceWithHistory(source, change)
                assertEquals(change, decisions.withdrawalChange(decision).awaitAsOne())
                assertTrue(decisions.activeDecisions().awaitAsList().isEmpty())
                assertTrue(decisions.decisionsForReview().awaitAsList().isEmpty())
                assertTrue(decisions.amountCorrectionsForLine(line).awaitAsList().isEmpty())
                assertNoProblems(database.integrityProblems())
            }
        }
}
