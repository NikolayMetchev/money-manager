package com.moneymanager.remotestorage.sync

import com.moneymanager.archive.ArchiveCodec
import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.database.LedgerLockedException
import com.moneymanager.database.LedgerOpenException
import com.moneymanager.importer.setLibraryBaseline
import com.moneymanager.localsettings.KEY_ARCHIVE_COMPRESSION_LEVEL
import com.moneymanager.remotestorage.RemoteStorageException
import com.moneymanager.session.Startup
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudDatabasesTest {
    @Test
    fun a_strategy_library_baseline_is_uploaded() =
        runTest {
            withDevices { _, first, _ ->
                first.create()
                first.connect()
                first.ledger.database.setLibraryBaseline("Strategy", "checksum")

                assertTrue(first.clouds.upload(first.ledger) is UploadResult.Uploaded)
                first.ledger.database.setLibraryBaseline("Strategy", "checksum")
                assertEquals(UploadResult.AlreadyThere, first.clouds.upload(first.ledger))
            }
        }

    @Test
    fun a_database_is_uploaded_and_opened_on_another_device() =
        runTest {
            withDevices { cloud, first, second ->
                first.create()
                first.add("Food")
                first.connect()

                val name = cloud.folder(CLOUD_FOLDER).names().single()
                assertTrue(first.ledger.mark() in name && name.endsWith(".mm2"))
                assertTrue(cloud.folder(null).names().isEmpty(), "Version 1 keeps its copies there")
                assertFalse(PASSWORD in first.settings.everything())

                second.openFromCloud()

                assertEquals(listOf("Food"), second.categories())
                assertEquals(first.ledger.mark(), second.ledger.mark())
                assertEquals(Standing.SAME, second.clouds.check(second.ledger).standing)
            }
        }

    @Test
    fun a_wrong_password_opens_nothing_and_changes_nothing() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.connect()
                val copy =
                    second.clouds
                        .browse(ACCOUNT)
                        .single()
                        .copies
                        .single()

                assertFailsWith<ArchiveDecryptionException> {
                    second.clouds.openFromCloud(ACCOUNT, copy, second.location, "wrong")
                }

                assertFalse(second.store.exists(second.location))
                assertNull(second.clouds.binding(second.location))

                first.restart()
                first.databases.open(first.location)
                assertFailsWith<ArchiveDecryptionException> { first.clouds.unlock(first.location, "wrong") }
                assertFalse(first.clouds.isUnlocked(first.location))
                assertFailsWith<CloudPasswordNeeded> { first.clouds.upload(first.ledger) }
            }
        }

    @Test
    fun a_change_here_is_uploaded() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                first.add("Food")

                assertEquals(Standing.UPLOAD, first.clouds.check(first.ledger).standing)
                assertNull(first.ledger.writeLock)
                assertTrue(first.clouds.upload(first.ledger) is UploadResult.Uploaded)

                assertEquals(Standing.SAME, first.clouds.check(first.ledger).standing)
                assertEquals(1, cloud.folder(CLOUD_FOLDER).names().size)
                assertEquals(UploadResult.AlreadyThere, first.clouds.upload(first.ledger))
            }
        }

    @Test
    fun a_newer_copy_locks_every_write_until_it_is_downloaded() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                second.add("Travel")
                second.clouds.upload(second.ledger)

                assertEquals(Standing.DOWNLOAD, first.clouds.check(first.ledger).standing)

                assertFailsWith<LedgerLockedException> { first.add("Food") }
                assertEquals(emptyList(), first.categories())

                // Also after a restart, when nothing has been checked and there may be no network.
                first.restart()
                first.databases.open(first.location)
                assertFailsWith<LedgerLockedException> { first.add("Food") }

                first.clouds.unlock(first.location, PASSWORD)
                first.clouds.download(first.databases)

                assertEquals(listOf("Travel"), first.categories())
                assertNull(first.ledger.writeLock)
                assertEquals(Standing.SAME, first.clouds.check(first.ledger).standing)
                first.add("Food")
            }
        }

    @Test
    fun when_both_changed_a_person_chooses_which_copy_to_keep() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                first.add("Food")
                second.add("Travel")
                second.clouds.upload(second.ledger)

                val comparison = first.clouds.check(first.ledger)
                assertEquals(Standing.BOTH_CHANGED, comparison.standing)
                assertTrue(first.clouds.upload(first.ledger) is UploadResult.Refused)
                assertFailsWith<ChangesNotInCloud> { first.clouds.download(first.databases) }
                assertEquals(listOf("Food"), first.categories())

                first.clouds.upload(first.ledger, replacing = comparison.copies.mapTo(mutableSetOf()) { it.mark })

                assertNull(first.ledger.writeLock)
                assertEquals(Standing.DOWNLOAD, second.clouds.check(second.ledger).standing)
                second.clouds.download(second.databases)
                assertEquals(listOf("Food"), second.categories())
            }
        }

    @Test
    fun changes_here_are_thrown_away_only_when_a_person_says_so() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                first.add("Food")
                second.add("Travel")
                second.clouds.upload(second.ledger)

                val downloaded = first.clouds.download(first.databases, discardChanges = true)

                assertEquals(listOf("Travel"), first.categories())
                assertEquals(listOf("Food"), first.categoriesAt(checkNotNull(downloaded.setAside)))
            }
        }

    @Test
    fun a_failed_download_leaves_the_database_as_it_was() =
        runTest {
            withDevices { cloud, first, second ->
                first.create()
                first.add("Food")
                first.connect()
                val folder = cloud.folder(CLOUD_FOLDER)
                // Files that have the name of a newer copy and are none.
                for (content in listOf("rubbish".encodeToByteArray(), ArchiveCodec.pack("rubbish".encodeToByteArray(), PASSWORD))) {
                    folder.list().forEach { folder.delete(it.id) }
                    folder.upload(null, "$NAME~${"f".repeat(32)}~0~elsewhere.mm2", content)

                    assertFailsWith<Exception> { first.clouds.download(first.databases) }

                    assertEquals(listOf("Food"), first.categories())
                }
                assertFailsWith<LedgerOpenException> { second.store.replace(second.location, "rubbish".encodeToByteArray()) }
                assertFalse(second.store.exists(second.location))
                val mark = first.ledger.mark()
                first.databases.close()
                assertFailsWith<LedgerOpenException> { first.store.replace(first.location, "rubbish".encodeToByteArray()) }
                first.databases.open(first.location)
                assertEquals(mark, first.ledger.mark())
            }
        }

    @Test
    fun an_upload_from_another_device_in_the_meantime_is_not_lost() =
        runTest {
            withDevices { cloud, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                first.add("Food")
                second.add("Travel")
                // The other device uploads after this one last looked, and before this one's file arrives.
                cloud.folder(CLOUD_FOLDER).beforeUpload = { second.clouds.upload(second.ledger) }

                val result = first.clouds.upload(first.ledger)

                assertTrue(result is UploadResult.Uploaded)
                assertEquals(Standing.BOTH_CHANGED, result.after.standing)
                assertEquals(2, result.after.copies.size)
                assertNotNull(first.ledger.writeLock)
                assertEquals(Standing.BOTH_CHANGED, second.clouds.check(second.ledger).standing)
                val theirs = result.after.copies.single { it.mark == second.ledger.mark() }
                assertFailsWith<SeveralCloudCopies> { first.clouds.download(first.databases) }
                first.clouds.download(first.databases, copy = theirs)
                assertEquals(listOf("Travel"), first.categories())
            }
        }

    @Test
    fun what_another_program_saved_during_a_download_is_not_lost() =
        runTest {
            withDevices { cloud, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                second.add("Travel")
                second.clouds.upload(second.ledger)
                cloud.folder(CLOUD_FOLDER).beforeDownload = { first.addFromAnotherProgram("Food") }

                assertFailsWith<ChangesNotInCloud> { first.clouds.download(first.databases) }

                assertEquals(listOf("Food"), first.categories())
            }
        }

    @Test
    fun a_database_that_is_not_here_is_restored_from_the_copy_that_is_chosen() =
        runTest {
            withDevices { cloud, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                first.add("Food")
                second.add("Travel")
                cloud.folder(CLOUD_FOLDER).beforeUpload = { second.clouds.upload(second.ledger) }
                first.clouds.upload(first.ledger)
                val theirs = second.ledger.mark()
                first.databases.close()
                first.store.delete(first.location)
                assertFailsWith<SeveralCloudCopies> { first.databases.open(first.location) }

                first.clouds.restore(first.location) { copies -> copies.single { it.mark == theirs } }
                first.databases.open(first.location)

                assertEquals(listOf("Travel"), first.categories())
            }
        }

    @Test
    fun a_replaced_copy_that_could_not_be_deleted_is_not_counted() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                cloud.folder(CLOUD_FOLDER).failDeletes = true
                first.add("Food")

                first.clouds.upload(first.ledger)

                assertEquals(2, cloud.folder(CLOUD_FOLDER).names().size)
                assertEquals(Standing.SAME, first.clouds.check(first.ledger).standing)
                assertEquals(
                    1,
                    first.clouds
                        .browse(ACCOUNT)
                        .single()
                        .copies.size,
                )
            }
        }

    @Test
    fun a_bound_database_that_is_not_here_is_fetched_when_it_is_opened() =
        runTest {
            withDevices { _, first, _ ->
                first.create()
                first.add("Food")
                first.connect()
                first.restart()
                first.store.delete(first.location)

                assertEquals(Startup.Open(first.location), first.databases.startup())
                val needed = assertFailsWith<CloudPasswordNeeded> { first.databases.open(first.location) }
                assertEquals(first.location, needed.location)
                first.clouds.unlock(first.location, PASSWORD)
                first.databases.open(first.location)

                assertEquals(listOf("Food"), first.categories())
                assertEquals(Standing.SAME, first.clouds.check(first.ledger).standing)
            }
        }

    @Test
    fun what_was_last_synced_is_remembered_over_a_restart() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                first.restart()
                first.databases.open(first.location)
                assertEquals(Standing.SAME, first.clouds.check(first.ledger).standing)
                first.add("Food")
                first.restart()
                first.databases.open(first.location)
                assertEquals(Standing.UPLOAD, first.clouds.check(first.ledger).standing)

                first.restart()
                second.add("Travel")
                second.clouds.upload(second.ledger)
                first.databases.open(first.location)
                assertEquals(Standing.BOTH_CHANGED, first.clouds.check(first.ledger).standing)
            }
        }

    @Test
    fun a_database_of_a_name_that_is_taken_is_only_written_over_when_asked() =
        runTest {
            withDevices { cloud, first, second ->
                first.create()
                first.add("Food")
                first.connect()
                second.create()
                second.add("Travel")

                val taken = assertFailsWith<CloudNameTaken> { second.connect() }
                assertEquals(listOf(NAME), taken.copies.map { it.database })
                assertNull(second.clouds.binding(second.location))
                second.clouds.connect(second.ledger, ACCOUNT, NAME, PASSWORD, replace = true)

                assertEquals(1, cloud.folder(CLOUD_FOLDER).names().size)
                assertEquals(Standing.DOWNLOAD, first.clouds.check(first.ledger).standing)
            }
        }

    @Test
    fun a_name_that_is_taken_while_connecting_is_not_bound() =
        runTest {
            withDevices { cloud, first, second ->
                first.create()
                second.create()
                // The first upload to arrive is made to wait for the other device to take the name.
                val folder = cloud.folder(CLOUD_FOLDER)
                val other = "$NAME~${"f".repeat(32)}~0~elsewhere.mm2"
                var looked = false
                folder.beforeList = {
                    if (looked) {
                        folder.beforeList = null
                        folder.upload(null, other, ByteArray(1))
                    }
                    looked = true
                }

                assertFailsWith<CloudNameTaken> { first.connect() }

                assertNull(first.clouds.binding(first.location))
                assertEquals(listOf(other), folder.names())
                first.add("Food")
            }
        }

    @Test
    fun signing_in_again_reaches_a_copy_whose_sign_in_is_refused() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                cloud.signInRefused = true
                assertFailsWith<RemoteStorageException> { first.clouds.check(first.ledger) }

                first.clouds.signInAgain(first.location)

                assertEquals(Standing.SAME, first.clouds.check(first.ledger).standing)
            }
        }

    @Test
    fun disconnecting_forgets_the_copy_and_unlocks() =
        runTest {
            withDevices { cloud, first, second ->
                first.create()
                first.connect()
                second.openFromCloud()
                second.add("Travel")
                second.clouds.upload(second.ledger)
                first.clouds.check(first.ledger)

                first.clouds.disconnect(first.location, first.ledger)

                assertNull(first.clouds.binding(first.location))
                first.add("Food")
                assertEquals(1, cloud.folder(CLOUD_FOLDER).names().size)
            }
        }

    @Test
    fun the_compression_level_is_the_fastest_until_chosen_and_is_kept_within_bounds() =
        runTest {
            withDevices { _, first, second ->
                val clouds = first.clouds
                assertEquals(ArchiveCodec.DEFAULT_COMPRESSION_LEVEL, clouds.compressionLevel)
                clouds.compressionLevel = 99
                assertEquals(ArchiveCodec.MAX_COMPRESSION_LEVEL, clouds.compressionLevel)
                clouds.compressionLevel = -3
                assertEquals(ArchiveCodec.MIN_COMPRESSION_LEVEL, clouds.compressionLevel)
                first.settings.putString(KEY_ARCHIVE_COMPRESSION_LEVEL, "fast")
                assertEquals(ArchiveCodec.DEFAULT_COMPRESSION_LEVEL, clouds.compressionLevel)
                clouds.compressionLevel = 6
                first.restart()
                assertEquals(6, first.clouds.compressionLevel)

                first.create()
                first.add("Food")
                first.connect()
                second.openFromCloud()
                assertContentEquals(listOf("Food").toTypedArray(), second.categories().toTypedArray())
            }
        }
}
