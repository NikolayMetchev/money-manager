package com.moneymanager.remotestorage.sync

import com.moneymanager.database.LedgerLockedException
import com.moneymanager.query.HistoryQueries
import com.moneymanager.remotestorage.testing.InMemoryCloud
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

private suspend fun Device.state(): CloudState? = clouds.status(databases).first()

private suspend fun Device.awaitState(wanted: (CloudState) -> Boolean): CloudState =
    checkNotNull(clouds.status(databases).first { it != null && wanted(it) })

/** [first] and [second] share a database, to which [second] has since added and uploaded. */
private suspend fun newerInCloud(
    first: Device,
    second: Device,
) {
    first.create()
    first.connect()
    second.openFromCloud()
    second.add("Travel")
    second.clouds.upload(second.ledger)
}

/** Both uploaded without seeing each other. */
private suspend fun uploadedTwice(
    cloud: InMemoryCloud,
    first: Device,
    second: Device,
) {
    first.create()
    first.connect()
    second.openFromCloud()
    first.add("Food")
    second.add("Travel")
    cloud.folder(CLOUD_FOLDER).beforeUpload = { second.clouds.upload(second.ledger) }
    first.clouds.upload(first.ledger)
}

@OptIn(ExperimentalCoroutinesApi::class)
class CloudStateTest {
    @Test
    fun there_is_no_state_without_a_database_that_has_a_copy() =
        runTest {
            withDevices { _, first, _ ->
                assertNull(first.state())
                first.create()
                assertNull(first.state())
                first.connect()
                assertEquals(NAME, first.state()?.name)
                first.clouds.disconnect(first.location, first.ledger)
                assertNull(first.state())
            }
        }

    @Test
    fun it_changes_when_a_save_is_made() =
        runTest {
            withDevices { _, first, _ ->
                first.create()
                first.connect()
                val words = mutableListOf<CloudWord?>()
                val watching =
                    first.clouds
                        .status(first.databases)
                        .onEach { words += it?.word }
                        .launchIn(backgroundScope + UnconfinedTestDispatcher(testScheduler))
                first.awaitState { it.word == CloudWord.UPLOADED }

                first.add("Food")

                val state = first.awaitState { it.word == CloudWord.NOT_UPLOADED }
                assertTrue(state.changed)
                assertEquals(Standing.UPLOAD, state.comparison?.standing)
                first.clouds.upload(first.ledger)
                first.awaitState { it.word == CloudWord.UPLOADED && !it.changed }
                assertEquals(CloudWord.UPLOADED, words.first())
                watching.cancel()
            }
        }

    @Test
    fun after_opening_it_says_not_checked_and_what_is_known_without_asking() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                first.restart()
                first.databases.open(first.location)
                cloud.offline = true

                val opened = checkNotNull(first.state())
                assertEquals(CloudWord.NOT_CHECKED, opened.word)
                assertNull(opened.comparison)
                assertNull(opened.lock)

                first.add("Food")
                assertEquals(CloudWord.NOT_UPLOADED, first.state()?.word)
            }
        }

    @Test
    fun a_newer_copy_that_was_seen_before_locks_it_from_the_start() =
        runTest {
            withDevices { _, first, second ->
                newerInCloud(first, second)
                val looked = first.clouds.look(first.ledger)
                assertEquals(CloudLock.NEWER_COPY, looked.lock)
                assertNull(looked.word)
                assertNotNull(first.ledger.writeLocks.value)

                first.restart()
                first.databases.open(first.location)

                assertEquals(CloudLock.SEEN_BEFORE, first.state()?.lock)
                assertNotNull(first.ledger.writeLocks.value)
            }
        }

    @Test
    fun it_says_which_way_the_copies_differ() =
        runTest {
            withDevices { _, first, second ->
                newerInCloud(first, second)
                // Opened before the cloud is looked at, so nothing locks it yet.
                first.add("Food")

                assertEquals(CloudLock.BOTH_CHANGED, first.clouds.look(first.ledger).lock)
            }
        }

    @Test
    fun two_uploads_that_did_not_see_each_other_are_said_as_such() =
        runTest {
            withDevices { cloud, first, second ->
                uploadedTwice(cloud, first, second)

                val state = checkNotNull(first.state())

                assertEquals(CloudLock.UPLOADED_TWICE, state.lock)
                assertEquals(
                    listOf("Jo's laptop", "Jo's phone"),
                    state.comparison
                        ?.copies
                        ?.map { it.device }
                        ?.sorted(),
                )
            }
        }

    @Test
    fun a_download_says_that_it_is_under_way() =
        runTest {
            withDevices { cloud, first, second ->
                newerInCloud(first, second)
                var during: CloudLock? = null
                cloud.folder(CLOUD_FOLDER).beforeDownload = {
                    first.clouds.look(first.ledger)
                    during = first.state()?.lock
                    assertNotNull(first.ledger.writeLock)
                }

                first.clouds.download(first.databases)

                assertEquals(CloudLock.DOWNLOADING, during)
                val after = checkNotNull(first.state())
                assertNull(after.lock)
                assertEquals(CloudWord.UPLOADED, after.word)
            }
        }

    @Test
    fun looking_never_takes_anyone_to_sign_in() =
        runTest {
            withDevices { cloud, first, _ ->
                first.create()
                first.connect()
                first.restart()
                first.databases.open(first.location)
                val signIns = cloud.signIns
                val cases =
                    listOf(
                        { cloud.signedOut = true } to CloudTrouble.SIGN_IN_AGAIN,
                        { cloud.signInRefused = true } to CloudTrouble.SIGN_IN_AGAIN,
                        { cloud.credentialsLocked = true } to CloudTrouble.CREDENTIALS_LOCKED,
                        { cloud.offline = true } to CloudTrouble.UNREACHABLE,
                    )
                for ([arrange, trouble] in cases) {
                    cloud.signedOut = false
                    cloud.signInRefused = false
                    cloud.credentialsLocked = false
                    cloud.offline = false
                    arrange()

                    val state = first.clouds.look(first.ledger)

                    assertEquals(trouble, state.trouble)
                    assertEquals(CloudWord.NOT_CHECKED, state.word)
                }
                assertEquals(signIns, cloud.signIns)

                cloud.offline = false
                val state = first.clouds.look(first.ledger)
                assertNull(state.trouble)
                assertEquals(CloudWord.UPLOADED, state.word)
            }
        }

    @Test
    fun a_copy_says_when_and_from_which_device_it_was_uploaded() =
        runTest {
            withDevices { _, first, _ ->
                first.create()
                val before = Clock.System.now() - 1.seconds
                first.connect()

                val copy =
                    first.clouds
                        .browse(ACCOUNT)
                        .single()
                        .copies
                        .single()

                assertEquals("Jo's laptop", copy.device)
                assertTrue(copy.uploadedAt in before..Clock.System.now())
            }
        }

    @Test
    fun the_binding_keeps_the_last_change_so_that_later_ones_can_be_listed() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.add("Food")
                first.connect()
                val agreed = checkNotNull(first.state()?.agreed)
                assertTrue(agreed.change > 0)
                second.openFromCloud()
                assertEquals(agreed.change, second.state()?.agreed?.change)

                first.add("Travel")
                first.add("Rent")

                val since = HistoryQueries(first.ledger.database).changes(limit = 10, after = agreed.change)
                assertEquals(2, since.size)
                assertEquals(agreed, first.state()?.agreed)
            }
        }

    @Test
    fun keeping_this_device_sets_the_clouds_copy_aside() =
        runTest {
            withDevices { _, first, second ->
                newerInCloud(first, second)
                // Opened before the cloud is looked at, so nothing locks it yet.
                first.add("Food")
                val shown = first.clouds.check(first.ledger).copies

                val uploaded = first.clouds.upload(first.ledger, replacing = shown.mapTo(mutableSetOf()) { it.mark })

                assertTrue(uploaded is UploadResult.Uploaded)
                val kept = uploaded.setAside.single()
                assertEquals(listOf("Travel"), first.categoriesAt(kept))
                assertTrue(kept in first.databases.known())
                assertNull(first.clouds.binding(kept))
                assertNull(first.ledger.writeLock)
                first.databases.open(kept)
                first.add("Rent")
            }
        }

    @Test
    fun of_two_uploads_the_one_not_chosen_is_set_aside_when_it_leaves_the_cloud() =
        runTest {
            withDevices { cloud, first, second ->
                uploadedTwice(cloud, first, second)
                val theirs = checkNotNull(first.state()?.comparison).copies.single { it.mark == second.ledger.mark() }

                val downloaded = first.clouds.download(first.databases, copy = theirs)
                // This device's copy is still in the cloud.
                assertNull(downloaded.setAside)
                assertEquals(CloudLock.UPLOADED_TWICE, first.state()?.lock)
                val uploaded = first.clouds.upload(first.ledger, replacing = checkNotNull(first.state()?.comparison).marks())

                assertTrue(uploaded is UploadResult.Uploaded)
                assertEquals(listOf("Food"), first.categoriesAt(uploaded.setAside.single()))
                assertEquals(1, cloud.folder(CLOUD_FOLDER).names().size)
                assertEquals(listOf("Travel"), first.categories())
            }
        }

    @Test
    fun writing_over_another_database_of_the_name_sets_it_aside() =
        runTest {
            withDevices { _, first, second ->
                first.create()
                first.add("Food")
                first.connect()
                second.create()

                second.clouds.connect(second.ledger, ACCOUNT, NAME, PASSWORD, replace = true)

                val kept = second.setAside().single()
                assertEquals(listOf("Food"), second.categoriesAt(kept))
            }
        }

    @Test
    fun a_download_that_loses_nothing_sets_nothing_aside() =
        runTest {
            withDevices { _, first, second ->
                newerInCloud(first, second)

                assertNull(first.clouds.download(first.databases).setAside)

                assertEquals(emptyList(), first.setAside())
            }
        }

    @Test
    fun a_newer_copy_stops_a_save_while_it_is_watched() =
        runTest {
            withDevices { _, first, second ->
                newerInCloud(first, second)
                assertNull(first.ledger.writeLocks.value)

                first.clouds.look(first.ledger)

                assertEquals(first.ledger.writeLock, first.ledger.writeLocks.value)
                val refused = runCatching { first.add("Food") }.exceptionOrNull()
                assertTrue(refused is LedgerLockedException)
            }
        }
}

private fun Comparison.marks(): Set<String> = copies.mapTo(mutableSetOf()) { it.mark }
