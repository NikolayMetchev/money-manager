package com.moneymanager.cli

import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.remotestorage.sync.CLOUD_FOLDER
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val PASSWORD = mapOf(Console.CLOUD_PASSWORD_ENV to CLOUD_PASSWORD)

private const val CHANGE =
    """{"name":"Here","recognise":{"kind":"csv","columns":["Date"]},"rules":[{"then":{
      "time":{"read":"{Date}","formats":["yyyy-MM-dd"]},"description":"x",
      "lines":{"own":{"is":"own","account":{"name":"A"},"asset":{"currency":"GBP"},"amount":"1"},
               "other":{"is":"claimed","account":{"name":"B"}}}}}]}"""

private suspend fun Fixture.change() {
    fileLedgerStore().open(location).use { it.database.saveImportStrategy("Here", CHANGE) }
}

private suspend fun Fixture.exists(): Boolean = fileLedgerStore().exists(location)

private inline fun <reified T> MmRun.read(): T = Json.decodeFromString<Envelope<T>>(stdout).data

class CloudCommandsTest {
    @Test
    fun statusReportsACloudBackedDatabasesCopy() =
        withFixture {
            connectToCloud()
            val synced = mm("status").read<StatusJson>().cloud
            change()

            val changed = mm("status").read<StatusJson>().cloud

            assertEquals(CloudStateJson("books", "in-memory", changed = false, newerInCloud = false, standing = null), synced)
            assertEquals(CloudStateJson("books", "in-memory", changed = true, newerInCloud = false, standing = null), changed)
        }

    @Test
    fun aDatabaseWithNoCloudCopyHasNoneInItsStatus() =
        withFixture {
            assertNull(mm("status").read<StatusJson>().cloud)
            assertEquals(ExitCodes.USAGE, mm("status", "--check").exitCode)
            assertEquals(ExitCodes.USAGE, mm("upload").exitCode)
            assertEquals(ExitCodes.USAGE, mm("download").exitCode)
            assertEquals(ExitCodes.USAGE, mm("--hydrate", "status").exitCode)
        }

    @Test
    fun aLocalDatabaseAsksNothingWhenItCloses() =
        withFixture {
            val run = mm("accounts", interactive = true)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertFalse("?" in run.stderr || "[Y/n]" in run.stderr, run.stderr)
        }

    @Test
    fun uploadSendsTheChangesAndThenHasNothingToDo() =
        withFixture {
            connectToCloud()
            change()

            val run = mm("upload", env = PASSWORD)
            val again = mm("upload", env = PASSWORD)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertEquals(CloudResultJson(location, "books", "same", moved = true), run.read<CloudResultJson>())
            assertFalse(again.read<CloudResultJson>().moved)
        }

    @Test
    fun uploadNeverWritesOverACopyItHasNotSeenUnlessTold() =
        withFixture {
            connectToCloud()
            uploadFromAnotherDevice()
            change()

            val refused = mm("upload", env = PASSWORD)

            assertEquals(ExitCodes.NEEDS_ATTENTION, refused.exitCode, refused.stderr)
            assertContains(refused.stderr, "--replace-cloud")
            assertEquals(ExitCodes.OK, mm("upload", "--replace-cloud", env = PASSWORD).exitCode)
        }

    @Test
    fun downloadTakesTheNewerCopy() =
        withFixture {
            connectToCloud()
            uploadFromAnotherDevice()

            val run = mm("download", env = PASSWORD)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertTrue(run.read<CloudResultJson>().moved)
            assertContains(mm("strategies").stdout, "Elsewhere")
        }

    @Test
    fun downloadKeepsLocalChangesUnlessTheyAreGivenUp() =
        withFixture {
            connectToCloud()
            uploadFromAnotherDevice()
            change()

            val refused = mm("download", env = PASSWORD)
            val declined = mm("download", env = PASSWORD, interactive = true, input = listOf("n"))

            assertEquals(ExitCodes.NEEDS_ATTENTION, refused.exitCode, refused.stderr)
            assertEquals(ExitCodes.NEEDS_ATTENTION, declined.exitCode, declined.stderr)
            assertContains(mm("strategies").stdout, "Here")

            val discarded = mm("download", "--discard-changes", env = PASSWORD)
            assertEquals(ExitCodes.OK, discarded.exitCode)
            assertFalse("Here" in mm("strategies").stdout)
            val kept = discarded.read<CloudResultJson>().setAside.single()
            assertContains(mm("--db", kept, "strategies").stdout, "Here")
        }

    @Test
    fun aCopyIsChosenWhenTwoDevicesUploadedAtOnceWhetherTheDatabaseIsHereOrNot() =
        withFixture {
            connectToCloud()
            change()
            cli.cloud.folder(CLOUD_FOLDER).beforeUpload = { uploadFromAnotherDevice() }
            mm("upload", env = PASSWORD)

            val unchosen = mm("download", env = PASSWORD)
            val marks =
                unchosen.stderr
                    .substringAfter("--copy`: ")
                    .trim()
                    .split(", ")
            val chosen = mm("download", "--copy", marks.first(), "--discard-changes", env = PASSWORD)

            assertEquals(ExitCodes.NEEDS_ATTENTION, unchosen.exitCode, unchosen.stderr)
            assertEquals(2, marks.size, unchosen.stderr)
            assertEquals(ExitCodes.NEEDS_ATTENTION, chosen.exitCode, chosen.stderr)
            assertEquals("bothChanged", chosen.read<CloudResultJson>().standing)
            assertContains(chosen.stderr, "--replace-cloud")

            fileLedgerStore().delete(location)
            val gone = mm("accounts", env = PASSWORD)
            val fetched = mm("download", "--copy", marks.last(), env = PASSWORD)

            assertEquals(ExitCodes.NEEDS_ATTENTION, gone.exitCode, gone.stderr)
            assertContains(gone.stderr, marks.last())
            assertTrue(fetched.read<CloudResultJson>().moved, fetched.stderr)
            assertTrue(exists())
        }

    @Test
    fun aFailedCommandNeverAsksForThePasswordOfTheCloudCopy() =
        withFixture {
            connectToCloud()
            change()

            val run = mm("--push", "sql", "DELETE FROM source", interactive = true)

            assertEquals(ExitCodes.USAGE, run.exitCode, run.stderr)
            assertFalse("Password" in run.stderr, run.stderr)
        }

    @Test
    fun aPasswordIsNeverWaitedForWithoutATerminalOrShown() =
        withFixture {
            connectToCloud()
            change()

            val none = mm("upload")
            val wrong = mm("upload", env = mapOf(Console.CLOUD_PASSWORD_ENV to "not the password"))

            assertEquals(ExitCodes.NEEDS_ATTENTION, none.exitCode, none.stderr)
            assertContains(none.stderr, Console.CLOUD_PASSWORD_ENV)
            assertEquals(ExitCodes.NEEDS_ATTENTION, wrong.exitCode, wrong.stderr)
            assertFalse("not the password" in wrong.stderr + wrong.stdout)
        }

    @Test
    fun aCommandThatChangesNothingAsksNothingWhenItCloses() =
        withFixture {
            connectToCloud()

            val run = mm("accounts", interactive = true)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertFalse("Upload" in run.stderr)
        }

    @Test
    fun aChangedDatabaseIsKeptAndNotUploadedUnlessThePersonSays() =
        withFixture {
            connectToCloud()
            change()

            val quiet = mm("accounts")
            val pushed = mm("--push", "accounts", env = PASSWORD)

            assertEquals(ExitCodes.OK, quiet.exitCode, quiet.stderr)
            assertContains(quiet.stderr, "not uploaded")
            assertEquals(ExitCodes.OK, pushed.exitCode, pushed.stderr)
            assertFalse(mm("status").read<StatusJson>().cloud?.changed ?: true)
        }

    @Test
    fun droppingTheLocalCopyNeedsTheCloudToHaveItAndItIsFetchedAgain() =
        withFixture {
            connectToCloud()
            change()

            val kept = mm("--drop-local", "accounts")

            assertEquals(ExitCodes.NEEDS_ATTENTION, kept.exitCode, kept.stderr)
            assertTrue(exists())

            assertEquals(ExitCodes.OK, mm("--push", "--drop-local", "accounts", env = PASSWORD).exitCode)
            assertFalse(exists())
            assertEquals(ExitCodes.OK, mm("accounts", env = PASSWORD).exitCode)
            assertTrue(exists())
        }

    @Test
    fun aCloudDatabaseRestoredForTheQueryIsDroppedAgain() =
        withFixture {
            connectToCloud()
            assertEquals(ExitCodes.OK, mm("--drop-local", "accounts").exitCode)

            val run = mm("sql", "SELECT 1 AS one", env = PASSWORD)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertFalse(exists())
        }

    @Test
    fun hydrateDownloadsBeforeTheCommandRuns() =
        withFixture {
            connectToCloud()
            uploadFromAnotherDevice()

            val run = mm("--hydrate", "strategies", env = PASSWORD)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertContains(run.stdout, "Elsewhere")
        }

    @Test
    fun unlockChecksThePasswordsAndKeepsNothing() =
        withFixture {
            connectToCloud()

            val run = mm("unlock", env = PASSWORD)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertEquals(UnlockJson("none", "unlocked"), run.read<UnlockJson>())
            assertEquals(ExitCodes.NEEDS_ATTENTION, mm("unlock").exitCode)
        }
}
