package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.writer.write
import com.moneymanager.importer.completeSetup
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.readBytes
import com.moneymanager.test.database.testLedgers
import com.moneymanager.test.database.writeOtherDatabase
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val MISSING_ASSET = 999L

private const val VERSION_1 =
    "This is a Money Manager 1 database, which can't be converted. Make a new one and add your files again. " +
        "Money Manager 1 still opens this one."

class LedgerStoreTest {
    @Test
    fun a_new_database_reopens_with_what_was_written() =
        withDatabase {
            assertFalse(store.exists(location))
            store.open(location).use { it.database.completeSetup() }

            assertTrue(store.exists(location))
            store.open(location).use {
                assertTrue(
                    it.database.read.settingsQueries
                        .setupWizardCompleted()
                        .awaitAsOne(),
                )
                assertEquals(emptyList(), it.database.integrityProblems())
            }
        }

    @Test
    fun a_failed_creation_deletes_what_it_made_and_the_next_one_succeeds() =
        runTest {
            var fail = true
            val ledgers = testLedgers { check(!fail) { "creation failed" } }
            val store = ledgers.store
            val location = ledgers.location

            val failure = assertFailsWith<IllegalStateException> { store.open(location) }

            assertEquals("creation failed", failure.message)
            assertFalse(store.exists(location))
            fail = false
            store.open(location).use {
                assertFalse(
                    it.database.read.settingsQueries
                        .setupWizardCompleted()
                        .awaitAsOne(),
                )
            }
            ledgers.delete()
        }

    @Test
    fun a_version_one_database_is_named_and_left_as_it_was() =
        withDatabase {
            writeOtherDatabase(versionOne = true)
            val before = readBytes()

            val failure = assertFailsWith<LedgerOpenException> { store.open(location) }

            assertEquals(
                VERSION_1,
                failure.message,
            )
            assertContentEquals(before, readBytes())
        }

    @Test
    fun another_programs_database_is_named_and_left_as_it_was() =
        withDatabase {
            writeOtherDatabase(versionOne = false)
            val before = readBytes()

            val failure = assertFailsWith<LedgerOpenException> { store.open(location) }

            assertEquals("This file is not a Money Manager database.", failure.message)
            assertContentEquals(before, readBytes())
        }

    @Test
    fun foreign_keys_are_on() =
        withDatabase {
            store.open(location).use {
                assertFails {
                    it.database.write.settingsQueries
                        .setDefaultCurrency(MISSING_ASSET)
                }
            }
        }

    @Test
    fun a_failure_in_a_nested_transaction_rolls_back_the_enclosing_one() =
        withDatabase {
            store.open(location).use { ledger ->
                val database = ledger.database
                assertFailsWith<IllegalStateException> {
                    database.transaction {
                        database.write.settingsQueries.completeSetupWizard()
                        database.transaction {
                            assertTrue(
                                database.read.settingsQueries
                                    .setupWizardCompleted()
                                    .awaitAsOne(),
                            )
                            error("nested")
                        }
                    }
                }
                assertFalse(
                    database.read.settingsQueries
                        .setupWizardCompleted()
                        .awaitAsOne(),
                )
            }
        }

    @Test
    fun a_locked_database_still_answers_a_persons_sql_and_keeps_its_mark() =
        withDatabase {
            store.open(location).use { ledger ->
                val mark = ledger.mark()
                ledger.lockWrites("locked")

                assertEquals(listOf("n"), ledger.runReadOnlySql("SELECT 1 AS n").columns)
                assertFailsWith<InvalidSqlException> { ledger.runReadOnlySql("DELETE FROM entity") }
                assertFailsWith<LedgerLockedException> {
                    ledger.database.write.settingsQueries
                        .completeSetupWizard()
                }
                assertEquals(mark, ledger.mark())
            }
        }

    private fun withDatabase(block: suspend TestLedgers.() -> Unit): TestResult =
        runTest {
            val ledgers = testLedgers()
            try {
                ledgers.block()
            } finally {
                ledgers.delete()
            }
        }
}
