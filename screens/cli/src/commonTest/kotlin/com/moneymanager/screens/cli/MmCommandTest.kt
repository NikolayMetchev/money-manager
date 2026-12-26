package com.moneymanager.screens.cli

import com.moneymanager.files.writeText
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal inline fun <reified T> MmRun.data(): T {
    assertEquals(ExitCodes.OK, exitCode, stderr)
    return Json.decodeFromString<Envelope<T>>(stdout).data
}

class MmCommandTest {
    @Test
    fun printsTheVersionAsJsonWhenStdoutIsRedirected() =
        runTest {
            val run = TestCli().run("version")

            assertEquals(VersionJson("9.9.9"), run.data<VersionJson>())
            assertContains(run.stdout, "\"schemaVersion\": 2")
        }

    @Test
    fun printsATableInATerminal() =
        runTest {
            val run = TestCli().run("version", interactive = true)

            assertEquals(ExitCodes.OK, run.exitCode)
            assertContains(run.stdout, "│ Version │ 9.9.9 ")
        }

    @Test
    fun tuiNeedsATerminal() =
        runTest {
            val run = TestCli().run("tui")

            assertEquals(ExitCodes.USAGE, run.exitCode)
            assertContains(run.stderr, "mm tui needs a terminal")
        }

    @Test
    fun tuiRefusesTheVaultPasswordOnStdin() =
        runTest {
            val run = TestCli().run("--vault-password-stdin", "tui")

            assertEquals(ExitCodes.USAGE, run.exitCode)
            assertContains(run.stderr, Console.VAULT_PASSWORD_ENV)
        }

    @Test
    fun usageErrorsExitWithTwo() =
        runTest {
            val cli = TestCli()

            assertEquals(ExitCodes.USAGE, cli.run("--bogus", "version").exitCode)
            assertEquals(ExitCodes.USAGE, cli.run("--format", "xml", "version").exitCode)
            assertEquals(ExitCodes.USAGE, cli.run().exitCode)
            assertEquals(ExitCodes.OK, cli.run("--help").exitCode)
        }

    @Test
    fun refusesToCreateADatabaseFromATypo() =
        runTest {
            val folder = TestFolder()
            try {
                val missing = folder.file("missing.db").toString()
                val run = TestCli().run("--db", missing, "status")

                assertEquals(ExitCodes.USAGE, run.exitCode)
                assertContains(run.stderr, "No database at ")
                assertFalse(fileLedgerStore().exists(missing))
            } finally {
                folder.delete()
            }
        }

    @Test
    fun asksForADatabaseWhenNoneIsRemembered() =
        runTest {
            val run = TestCli().run("status")

            assertEquals(ExitCodes.USAGE, run.exitCode)
            assertContains(run.stderr, "pass --db")
        }

    @Test
    fun saysThatTheDatabaseOpenedLastIsGone() =
        runTest {
            val folder = TestFolder()
            try {
                val cli = TestCli()
                val location = fileLedgerStore().open(folder.file("test.db").toString()).use { it.location }
                assertEquals(ExitCodes.OK, cli.run("--db", location, "status").exitCode)
                kotlinx.io.files.SystemFileSystem
                    .delete(folder.file("test.db"))

                val run = cli.run("status")

                assertEquals(ExitCodes.USAGE, run.exitCode)
                assertContains(run.stderr, "is no longer there")
                assertFalse(fileLedgerStore().exists(location))
            } finally {
                folder.delete()
            }
        }

    @Test
    fun anUnrelatedFileIsAnErrorAndStaysAsItWas() =
        runTest {
            val folder = TestFolder()
            try {
                val file = folder.file("notes.txt")
                writeText(file, "notes")

                val run = TestCli().run("--db", file.toString(), "status")

                assertEquals(ExitCodes.ERROR, run.exitCode)
                assertContains(run.stderr, "not a Money Manager database")
                assertEquals("notes", com.moneymanager.files.readText(file))
            } finally {
                folder.delete()
            }
        }

    @Test
    fun statusReportsTheDatabaseAndRemembersIt() =
        withFixture {
            val status = mm("status").data<StatusJson>()

            assertEquals(location, status.database)
            assertTrue(status.sizeBytes > 0)
            assertFalse(status.setUp)
            assertEquals(CountsJson(5, 4, 2, 6, 9, 0, 0, 1), status.counts)
            assertEquals("none", status.credentials.state)

            // The next run opens the remembered database without --db.
            assertEquals(location, cli.run("status").data<StatusJson>().database)
        }

    @Test
    fun statusSaysThatACredentialsFileIsLocked() =
        withFixture {
            val beside = location.substringBeforeLast('/') + "/money-manager.credentials"
            writeText(kotlinx.io.files.Path(beside), "not opened")

            val status = mm("status").data<StatusJson>()

            assertEquals(CredentialsJson("locked", beside), status.credentials)
            assertContains(mm("status", interactive = true).stdout, "locked")
        }
}
