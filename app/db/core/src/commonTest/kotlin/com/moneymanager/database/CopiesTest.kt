package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.importer.completeSetup
import com.moneymanager.importer.setLibraryBaseline
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CopiesTest {
    @Test
    fun only_a_transaction_that_saves_rows_gets_a_new_mark() =
        withLedger { ledger ->
            val database = ledger.database
            val before = ledger.mark()
            database.setLibraryBaseline("Strategy", null)
            assertEquals(before, ledger.mark())

            database.transaction {
                ledger.databaseForRules.transaction { ledger.databaseForRules.setLibraryBaseline("Strategy", "first") }
                val renewed = ledger.mark()
                assertNotEquals(before, renewed)
                database.setLibraryBaseline("Strategy", "second")
                assertEquals(renewed, ledger.mark())
            }
            val saved = ledger.mark()
            database.setLibraryBaseline("Strategy", "second")
            assertEquals(saved, ledger.mark())
            database.transaction {
                database.setLibraryBaseline("Strategy", null)
                assertNotEquals(saved, ledger.mark())
                rollback()
            }
            assertEquals(saved, ledger.mark())

            database.setLibraryBaseline("Strategy", null)
            assertNotEquals(saved, ledger.mark())
        }

    @Test
    fun the_ledger_shows_what_is_saved_while_a_copy_is_worked_on_and_takes_it_in_one_go() =
        withLedger { ledger ->
            val recorded =
                ledger.onCopy { copy ->
                    copy.recording { database ->
                        database.completeSetup()
                        assertTrue(database.setupDone())
                        assertFalse(ledger.database.setupDone())
                    }
                }

            assertFalse(ledger.database.setupDone())
            val before = ledger.mark()
            assertTrue(ledger.write(recorded.writes))
            assertNotEquals(before, ledger.mark())
            assertTrue(ledger.database.setupDone())
        }

    @Test
    fun a_copy_holds_what_is_saved_under_the_same_mark() =
        withLedger { ledger ->
            ledger.database.completeSetup()

            ledger.onCopy { copy ->
                assertTrue(copy.database.setupDone())
                assertEquals(
                    ledger.mark(),
                    copy.database.read.ledgerQueries
                        .mark()
                        .awaitAsOne(),
                )
            }
        }

    @Test
    fun what_was_worked_out_on_a_copy_is_refused_once_the_ledger_has_changed() =
        withLedger { ledger ->
            val recorded = ledger.onCopy { copy -> copy.recording { it.completeSetup() } }
            ledger.database.setLibraryBaseline("Strategy", "checksum")

            assertFalse(ledger.write(recorded.writes))
            assertFalse(ledger.database.setupDone())
        }

    private suspend fun LedgerDatabase.setupDone(): Boolean = read.settingsQueries.setupWizardCompleted().awaitAsOne()

    private fun withLedger(test: suspend (Ledger) -> Unit): TestResult =
        runTest {
            val ledgers = testLedgers()
            try {
                ledgers.store.open(ledgers.location).use { test(it) }
            } finally {
                ledgers.delete()
            }
        }
}
