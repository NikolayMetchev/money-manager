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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DecisionsTest {
    @Test
    fun `a lost amount correction survives reopen and erasure clears it even after withdrawal`() =
        runTest {
            val path = Path(SystemTemporaryDirectory, "mm-decision-${Random.nextLong().toULong()}.db")
            try {
                val [source, change, decision] =
                    withFileLedger(path) { database ->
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
                            decisions.linkDecisionSource(decision, source)
                            assertEquals(listOf(decision), decisions.activeDecisions().awaitAsList())
                            database.dropCorrectedLine(line, change, """{"amount":"-2400"}""")
                            Triple(source, change, decision)
                        }
                    }
                withFileLedger(path) { database ->
                    val decisions = database.decisionsQueries
                    assertEquals(decision, decisions.decisionsForReview().awaitAsOne().decision_id)
                    assertTrue(decisions.activeDecisions().awaitAsList().isEmpty())
                    decisions.withdrawDecision(decision, change)
                    assertTrue(decisions.decisionsForReview().awaitAsList().isEmpty())
                    decisions.eraseDecisionSource(source)
                    assertFalse(decisions.storedDecision(decision).awaitAsOne())
                    assertTrue(decisions.activeDecisions().awaitAsList().isEmpty())
                    assertTrue(decisions.decisionsForReview().awaitAsList().isEmpty())
                }
            } finally {
                SystemFileSystem.delete(path, mustExist = false)
            }
        }
}
