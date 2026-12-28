package com.moneymanager.remotestorage.sync

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val UPLOAD_AND_DROP = CloseChoice(upload = true, keepLocal = false)
private val DROP = CloseChoice(upload = false, keepLocal = false)

class CloudCloseTest {
    @Test
    fun a_database_without_a_copy_just_closes() =
        runTest {
            withDevices { _, first, _ ->
                first.create()

                assertNull(first.clouds.closeQuestion(first.databases))
                assertEquals(CloseResult(uploaded = false, keptLocal = true), first.clouds.close(first.databases, DROP))
                assertTrue(first.store.exists(first.location))
            }
        }

    @Test
    fun a_cloud_that_never_answers_does_not_keep_the_database_from_closing() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                first.add("Food")
                cloud.folder(CLOUD_FOLDER).beforeList = { awaitCancellation() }

                val question = checkNotNull(first.clouds.closeQuestion(first.databases))

                assertNull(question.comparison)
                assertTrue(question.changed)
            }
        }

    @Test
    fun uploading_and_then_deleting_it_here() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.connect()
                first.add("Food")
                val question = checkNotNull(first.clouds.closeQuestion(first.databases))
                assertTrue(question.changed)
                assertFalse(question.needsPassword)
                assertEquals(Standing.UPLOAD, question.comparison?.standing)

                val result = first.clouds.close(first.databases, UPLOAD_AND_DROP)

                assertEquals(CloseResult(uploaded = true, keptLocal = false), result)
                assertFalse(first.store.exists(first.location))
                second.openFromCloud()
                assertEquals(listOf("Food"), second.categories())
            }
        }

    @Test
    fun changes_that_are_not_in_the_cloud_are_kept_unless_a_person_says_otherwise() =
        runTest {
            withDevices { _, first, _ ->
                first.create()
                first.connect()
                first.add("Food")

                val kept = first.clouds.close(first.databases, DROP)

                assertEquals(CloseResult(uploaded = false, keptLocal = true, problem = CloseProblem.NOT_IN_CLOUD), kept)
                first.databases.open(first.location)
                assertEquals(listOf("Food"), first.categories())
                first.add("Travel")

                val dropped = first.clouds.close(first.databases, DROP.copy(discardChanges = true))

                assertEquals(CloseResult(uploaded = false, keptLocal = false), dropped)
                assertFalse(first.store.exists(first.location))
            }
        }

    @Test
    fun the_only_copy_of_a_database_is_never_deleted() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                val folder = cloud.folder(CLOUD_FOLDER)
                folder.list().forEach { folder.delete(it.id) }

                val result = first.clouds.close(first.databases, DROP.copy(discardChanges = true))

                assertEquals(CloseProblem.NOT_IN_CLOUD, result.problem)
                assertTrue(first.store.exists(first.location))
            }
        }

    @Test
    fun what_another_program_saved_while_closing_is_not_deleted() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                val folder = cloud.folder(CLOUD_FOLDER)
                folder.beforeList = {
                    folder.beforeList = null
                    first.addFromAnotherProgram("Food")
                }

                val result = first.clouds.close(first.databases, DROP)

                assertEquals(CloseResult(uploaded = false, keptLocal = true, problem = CloseProblem.NOT_IN_CLOUD), result)
                first.databases.open(first.location)
                assertEquals(listOf("Food"), first.categories())
            }
        }

    @Test
    fun a_wrong_password_keeps_the_database_here() =
        runTest {
            withDevices { _, first, _ ->
                first.create()
                first.connect()
                first.add("Food")
                first.restart()
                first.databases.open(first.location)
                val question = checkNotNull(first.clouds.closeQuestion(first.databases))
                assertTrue(question.changed)
                assertTrue(question.needsPassword)

                val result = first.clouds.close(first.databases, UPLOAD_AND_DROP.copy(password = "wrong"))

                assertEquals(CloseResult(uploaded = false, keptLocal = true, problem = CloseProblem.WRONG_PASSWORD), result)
                assertNull(first.databases.current.value)
                assertTrue(first.store.exists(first.location))
            }
        }

    @Test
    fun without_a_network_the_database_is_kept_here() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                cloud.offline = true
                assertNull(checkNotNull(first.clouds.closeQuestion(first.databases)).comparison)

                val result = first.clouds.close(first.databases, UPLOAD_AND_DROP)

                assertEquals(CloseProblem.CLOUD_UNAVAILABLE, result.problem)
                assertTrue(result.keptLocal)
                assertTrue(first.store.exists(first.location))
            }
        }

    @Test
    fun when_both_changed_nothing_is_written_over_or_deleted_without_a_choice() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                first.add("Food")
                second.add("Travel")
                second.clouds.upload(second.ledger)
                val question = checkNotNull(first.clouds.closeQuestion(first.databases))
                assertEquals(Standing.BOTH_CHANGED, question.comparison?.standing)

                val result = first.clouds.close(first.databases, UPLOAD_AND_DROP)

                assertEquals(CloseResult(uploaded = false, keptLocal = true, problem = CloseProblem.CHANGED_IN_CLOUD), result)
                assertTrue(first.store.exists(first.location))
                assertEquals(Standing.SAME, second.clouds.check(second.ledger).standing)
            }
        }
}
