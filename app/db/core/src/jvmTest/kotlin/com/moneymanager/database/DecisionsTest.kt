package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.writer.write
import com.moneymanager.importer.dropCorrectedLine
import com.moneymanager.importer.eraseSourceWithHistory
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.read.testReads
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
                                val ledgerReads = database.read.ledgerQueries
                                val ledgerWrites = database.write.ledgerQueries
                                val decisionsReads = database.read.decisionsQueries
                                val testDecisionsReads = database.testReads.decisionReadsQueries
                                val decisionsWrites = database.write.decisionsQueries
                                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                                val source = ledgerReads.lastId().awaitAsOne()
                                ledgerWrites.insertRecord(source, "2026-12-01", "Transfer")
                                val record = ledgerReads.lastId().awaitAsOne()
                                ledgerWrites.insertLine(record, source, 0, "OWN", "Monzo", "GBP", "-25")
                                val line = ledgerReads.lastId().awaitAsOne()
                                val change = database.insertTestChange("2026-12-01T00:00:00Z")
                                decisionsWrites.insertDecision(change)
                                val decision = ledgerReads.lastId().awaitAsOne()
                                decisionsWrites.correctAmount(decision, line, "-2400")
                                assertEquals(listOf(source), decisionsReads.decisionSources(decision).awaitAsList())
                                assertEquals(listOf(decision), testDecisionsReads.activeDecisions().awaitAsList())
                                database.dropCorrectedLine(line, change, RecordContext(record, "2026-12-01", "Coffee", emptyList()))
                                assertNoProblems(database.integrityProblems())
                                Triple(source, change, decision)
                            }
                        }
                    withCheckedFileLedger(path) { database ->
                        val decisionsReads = database.read.decisionsQueries
                        val testDecisionsReads = database.testReads.decisionReadsQueries
                        val decisionsWrites = database.write.decisionsQueries
                        val review = decisionsReads.decisionsForReview().awaitAsOne()
                        assertEquals(decision, review.decision_id)
                        assertTrue(review.content.contains("-2400"))
                        assertTrue(review.content.contains("-25"))
                        assertTrue(testDecisionsReads.activeDecisions().awaitAsList().isEmpty())
                        if (withdrawBeforeErasure) {
                            decisionsWrites.withdrawDecision(decision, change)
                            assertTrue(decisionsReads.decisionsForReview().awaitAsList().isEmpty())
                        }
                        val erasure =
                            database.transactionWithResult {
                                val erasure = database.insertTestChange("2026-12-02T00:00:00Z")
                                database.eraseSourceWithHistory(source, erasure)
                                erasure
                            }
                        assertTrue(testDecisionsReads.storedDecision(decision).awaitAsOne())
                        assertEquals(
                            if (withdrawBeforeErasure) change else erasure,
                            testDecisionsReads.withdrawalChange(decision).awaitAsOne(),
                        )
                        assertTrue(testDecisionsReads.activeDecisions().awaitAsList().isEmpty())
                        assertTrue(decisionsReads.decisionsForReview().awaitAsList().isEmpty())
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
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val decisionsReads = database.read.decisionsQueries
                val testDecisionsReads = database.testReads.decisionReadsQueries
                val decisionsWrites = database.write.decisionsQueries
                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                val source = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertRecord(source, "2026-12-01", "Payment")
                val record = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertLine(record, source, 0, "OWN", "Bank", "GBP", "-25")
                val line = ledgerReads.lastId().awaitAsOne()
                val change = database.insertTestChange("2026-12-01T00:00:00Z")
                decisionsWrites.insertDecision(change)
                val decision = ledgerReads.lastId().awaitAsOne()
                decisionsWrites.correctAmount(decision, line, "-24")
                assertEquals(listOf(decision), testDecisionsReads.activeDecisions().awaitAsList())
                database.eraseSourceWithHistory(source, change)
                assertEquals(change, testDecisionsReads.withdrawalChange(decision).awaitAsOne())
                assertTrue(testDecisionsReads.activeDecisions().awaitAsList().isEmpty())
                assertTrue(decisionsReads.decisionsForReview().awaitAsList().isEmpty())
                assertTrue(testDecisionsReads.amountCorrectionsForLine(line).awaitAsList().isEmpty())
                assertNoProblems(database.integrityProblems())
            }
        }
}
