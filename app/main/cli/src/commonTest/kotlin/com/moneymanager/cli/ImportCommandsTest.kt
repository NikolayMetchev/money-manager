package com.moneymanager.cli

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.testing.TEST_VAULT_PASSWORD
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LedgerStore
import com.moneymanager.database.writer.write
import com.moneymanager.files.readText
import com.moneymanager.files.writeText
import com.moneymanager.importer.removeImportStrategy
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.terminal.Interrupts
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

private const val INSTALLATION = "11111111111111111111111111111111"

// Where the desktop app keeps it, so that both are one device.
internal const val INSTALLATION_KEY = "v2.device.installation"

private const val STATEMENT = "Date,Amount\n2026-05-01,-5\n"

private const val UNKNOWN = "Foo,Bar\n1,2\n"

private fun fileStrategy(description: String) =
    """
    {"name":"Statements","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[{"then":{
      "time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
      "description":"$description",
      "lines":{"own":{"is":"own","account":{"name":"Current"},"asset":{"currency":"GBP"},"amount":"{Amount}"},
               "other":{"is":"claimed","account":{"name":"Shop"}}}
    }}]}
    """.trimIndent()

private const val API_STRATEGY =
    """
    {"name":"Bank","api":{"url":"https://bank.example"},"requests":[{"name":"payments","path":"/payments",
      "items":"payments","rules":[{"then":{
        "time":{"read":"{date}","formats":["yyyy-MM-dd"]},
        "description":"{id}",
        "lines":{"own":{"is":"own","account":{"name":"Bank account"},"asset":{"currency":"GBP"},"amount":"{amount}"},
                 "other":{"is":"claimed","account":{"name":"Cafe"}}}
      }}]}]}
    """.trimIndent()

private val SECRET_STRATEGY =
    API_STRATEGY.replace(
        """"https://bank.example"""",
        """"https://bank.example","auth":{"token":{"secret":"token"}}""",
    )

private const val SECRET = "s3cr3t-token-value"

// A strategy that takes both amounts from the file, so that a file can say a transfer that doesn't add up: the strategy
// reads it, and the engine refuses it.
private const val BOTH_SIDES =
    """
    {"name":"Both sides","recognise":{"kind":"csv","columns":["Day","Paid","Got"]},"rules":[{"then":{
      "time":{"read":"{Day}","formats":["yyyy-MM-dd"]},
      "description":"Both",
      "lines":{"own":{"is":"own","account":{"name":"Current"},"asset":{"currency":"GBP"},"amount":"{Paid}"},
               "other":{"is":"claimed","account":{"name":"Shop"},"amount":"{Got}"}}
    }}]}
    """.trimIndent()

private const val UNBALANCED = "Day,Paid,Got\n2026-05-04,-1,-2\n"

private const val NEWER = "Date,Amount\n2026-05-03,-9\n"

private const val PAYMENTS = """{"payments":[{"id":"p1","date":"2026-05-02","amount":"-7"}]}"""

private suspend fun LedgerDatabase.addFolder(
    name: String,
    path: String,
) {
    write.importFoldersQueries.registerDevice(INSTALLATION, "Laptop")
    val device =
        read.importFoldersQueries
            .deviceByInstallation(INSTALLATION)
            .awaitAsOne()
            .id
    // The native driver only gives the new row's id on the connection that inserted it.
    transaction {
        write.importFoldersQueries.insertFolder(name)
        write.importFoldersQueries.saveLocalFolder(read.ledgerQueries.lastId().awaitAsOne(), device, path)
    }
}

/** A file is reported with the separators of the platform it is on. */
private fun nameOf(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')

class ImportCommandsTest {
    private var serverStatus = 200

    private var asked = 0

    private val server =
        HttpTransport {
            asked++
            HttpReply(serverStatus, if (serverStatus == 200) PAYMENTS else "{}")
        }

    /** A database with a folder of two files, one of which no strategy fits, and a connection to a made-up bank. */
    private fun withImports(block: suspend Fixture.(TestFolder) -> Unit): TestResult =
        runTest(timeout = 3.minutes) {
            val folder = TestFolder()
            val files = TestFolder()
            try {
                writeText(files.file("statement.csv"), STATEMENT)
                writeText(files.file("unknown.csv"), UNKNOWN)
                val ledger = fileLedgerStore().open(folder.file("test.db").toString())
                ledger.use {
                    it.database.saveImportStrategy("Statements", fileStrategy("First"))
                    it.database.saveImportStrategy("Bank", API_STRATEGY)
                    it.database.addFolder("Statements", files.path)
                    Connections(it.database, inMemoryCredentialVault()).register("Alice", "Bank")
                }
                val cli = TestCli(http = server)
                cli.settings.putString(INSTALLATION_KEY, "\"$INSTALLATION\"")
                Fixture(cli, ledger.location).block(files)
            } finally {
                files.delete()
                folder.delete()
            }
        }

    private fun MmRun.summary(): ImportJson =
        kotlinx.serialization.json.Json
            .decodeFromString<Envelope<ImportJson>>(stdout)
            .data

    private suspend fun Fixture.balances(): String = json("accounts")

    @Test
    fun importAllImportsBothAndListsWhatNeedsAPerson() =
        withImports {
            val run = mm("import", "all")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            val summary = run.summary()
            assertEquals(listOf("statement.csv" to "added"), summary.files.map { it.file to it.status })
            assertEquals(listOf("file" to "Statements/unknown.csv"), summary.needsAttention.map { it.kind to it.subject })
            assertEquals(listOf("Alice" to "added"), summary.downloads.map { it.connection to it.status })
            assertEquals(2, summary.transactions.made)
            assertContains(run.stderr, "need attention")
        }

    @Test
    fun importDirsGolden() =
        withImports {
            val run = mm("import", "dirs")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertEquals(IMPORT_GOLDEN, run.stdout.trim())
        }

    @Test
    fun importPrintsATableInATerminal() =
        withImports {
            val run = mm("import", "dirs", interactive = true)

            assertContains(run.stdout, "statement.csv")
            assertContains(run.stdout, "1 made, 0 changed, 0 removed")
        }

    @Test
    fun aFolderOnAnotherDeviceIsLeftToThatDevice() =
        withImports {
            cli.settings.remove(INSTALLATION_KEY)

            val run = mm("import", "dirs")

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertEquals(listOf("elsewhere"), run.summary().folders.map { it.status })
        }

    @Test
    fun aFolderThatFailsDoesNotStopTheOthers() =
        withImports { files ->
            fileLedgerStore().open(location).use { there -> there.database.addFolder("Gone", Path(files.path, "missing").toString()) }

            val run = mm("import", "dirs")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertEquals(listOf("statement.csv"), run.summary().files.map { it.file })
            assertContains(run.summary().needsAttention.map { it.subject }, "Gone")
        }

    @Test
    fun aReplacedFileThatWouldLoseTransactionsWaitsForAPerson() =
        withImports { files ->
            mm("import", "dirs")
            val before = balances()
            writeText(files.file("statement.csv"), "Date,Amount\n2026-05-03,-9\n")

            val held = mm("import", "dirs")

            assertEquals(ExitCodes.NEEDS_ATTENTION, held.exitCode, held.stderr)
            assertContains(held.summary().needsAttention.map { it.kind }, "replaces")
            assertEquals(before, balances())

            val removed = mm("import", "dirs", "--replaced", "remove")

            assertEquals(1, removed.summary().transactions.removed, removed.stdout)
        }

    /** The first statement is added, then replaced by a newer one beside a file that gets the whole folder refused. */
    private suspend fun Fixture.replaceBesideARefusedFile(
        files: TestFolder,
        vararg options: String,
    ): MmRun {
        fileLedgerStore().open(location).use { there -> there.database.saveImportStrategy("Both sides", BOTH_SIDES) }
        mm("import", "dirs")
        writeText(files.file("statement.csv"), NEWER)
        writeText(files.file("unbalanced.csv"), UNBALANCED)
        return mm("import", "dirs", *options)
    }

    @Test
    fun aRefusedFileDoesNotLetAReplacementThroughUnasked() =
        withImports { files ->
            val run = replaceBesideARefusedFile(files)

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertEquals(
                listOf("statement.csv"),
                run
                    .summary()
                    .files
                    .filter { it.status == "held" }
                    .map { nameOf(it.file) },
            )
            assertEquals(
                listOf("unbalanced.csv"),
                run
                    .summary()
                    .files
                    .filter { it.status == "failed" }
                    .map { nameOf(it.file) },
            )
            assertContains(balances(), "\"-5\"")
        }

    @Test
    fun aRefusedFileDoesNotStopBothBeingKept() =
        withImports { files ->
            val run = replaceBesideARefusedFile(files, "--replaced", "keep")

            assertEquals(0, run.summary().transactions.removed, run.stdout)
            assertContains(balances(), "\"-14\"")
        }

    @Test
    fun aRefusedFileDoesNotStopTheOldOneBeingRemoved() =
        withImports { files ->
            val run = replaceBesideARefusedFile(files, "--replaced", "remove")

            assertEquals(1, run.summary().transactions.removed, run.stdout)
            assertContains(balances(), "\"-9\"")
        }

    @Test
    fun filesThatSwappedNamesBesideARefusedOneAreBothKept() =
        withImports { files ->
            fileLedgerStore().open(location).use { there -> there.database.saveImportStrategy("Both sides", BOTH_SIDES) }
            writeText(files.file("second.csv"), NEWER)
            mm("import", "dirs")
            val before = balances()
            writeText(files.file("statement.csv"), NEWER)
            writeText(files.file("second.csv"), STATEMENT)
            writeText(files.file("unbalanced.csv"), UNBALANCED)

            val run = mm("import", "dirs", "--replaced", "remove")

            assertEquals(0, run.summary().transactions.removed, run.stdout)
            assertEquals(before, balances())
        }

    @Test
    fun importWithAnUnknownFolderIsAUsageError() =
        withImports {
            val run = mm("import", "dirs", "--dir", "Nope")

            assertEquals(ExitCodes.USAGE, run.exitCode, run.stderr)
            assertContains(run.stderr, "No import folder is named 'Nope'. Known: Statements")
            assertEquals(ExitCodes.USAGE, mm("import", "read-again", "--dir", "Nope").exitCode)
        }

    @Test
    fun importApisDownloadsOnlyWhatIsNew() =
        withImports {
            val first = mm("import", "apis", "--strategy", "bank")
            val again = mm("import", "apis")

            assertEquals(ExitCodes.OK, first.exitCode, first.stderr)
            assertEquals(1, first.summary().transactions.made)
            assertEquals(ExitCodes.OK, again.exitCode, again.stderr)
            assertEquals(0, again.summary().transactions.made)
        }

    @Test
    fun importApisReportsARejectedTokenAsNeedingAttention() =
        withImports {
            serverStatus = 401

            val run = mm("import", "apis")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertEquals(0, run.summary().transactions.made)
            assertContains(run.stderr, "Alice")
        }

    @Test
    fun aSecretInALockedCredentialsFileIsNeverAskedForWithoutATerminal() =
        withImports {
            fileLedgerStore().open(location).use { there ->
                there.database.saveImportStrategy("Bank", SECRET_STRATEGY)
                val vault = fileVault(there.location)
                vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
            }

            val run = mm("import", "apis")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertEquals(listOf("held"), run.summary().downloads.map { it.status })
            assertContains(run.stderr, Console.VAULT_PASSWORD_ENV)
            assertFalse(TEST_VAULT_PASSWORD in run.stderr + run.stdout)
        }

    @Test
    fun aServerThatTheSecretsWerentGivenForIsAgreedToBeforeItIsAsked() =
        withImports {
            fileLedgerStore().open(location).use { there ->
                there.database.saveImportStrategy("Bank", SECRET_STRATEGY)
                val vault = fileVault(there.location)
                vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
                val connections = Connections(there.database, vault)
                connections.saveSecrets(connections.list().single(), mapOf("token" to SECRET))
                there.database.saveImportStrategy("Bank", SECRET_STRATEGY.replace("bank.example", "elsewhere.example"))
            }
            val password = mapOf(Console.VAULT_PASSWORD_ENV to TEST_VAULT_PASSWORD)

            val held = mm("import", "apis", env = password)
            val refused = mm("import", "apis", env = password, interactive = true, input = listOf("n"))

            assertEquals(ExitCodes.NEEDS_ATTENTION, held.exitCode, held.stderr)
            assertEquals(listOf("held"), held.summary().downloads.map { it.status })
            assertContains(held.stderr, "--allow-server https://elsewhere.example")
            assertEquals(ExitCodes.NEEDS_ATTENTION, refused.exitCode, refused.stderr)
            assertEquals(0, asked)

            val agreed = mm("import", "apis", "--allow-server", "HTTPS://Elsewhere.example:443/", env = password)
            val after = mm("import", "apis", env = password)

            assertEquals(ExitCodes.OK, agreed.exitCode, agreed.stderr)
            assertEquals(listOf("added"), agreed.summary().downloads.map { it.status })
            assertEquals(1, agreed.summary().transactions.made)
            assertEquals(ExitCodes.OK, after.exitCode, after.stderr)
            assertEquals(ExitCodes.USAGE, mm("import", "apis", "--allow-server", "elsewhere").exitCode)
        }

    @Test
    fun answeringYesInATerminalAgreesToTheServer() =
        withImports {
            fileLedgerStore().open(location).use { there ->
                there.database.saveImportStrategy("Bank", SECRET_STRATEGY)
                val vault = fileVault(there.location)
                vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
                val connections = Connections(there.database, vault)
                connections.saveSecrets(connections.list().single(), mapOf("token" to SECRET))
                there.database.saveImportStrategy("Bank", SECRET_STRATEGY.replace("bank.example", "elsewhere.example"))
            }

            val run =
                mm(
                    "import",
                    "apis",
                    env = mapOf(Console.VAULT_PASSWORD_ENV to TEST_VAULT_PASSWORD),
                    interactive = true,
                    input = listOf("y"),
                )

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertEquals(1, asked)
            assertContains(run.stderr, "https://elsewhere.example")
        }

    @Test
    fun aLockedCredentialsFileIsSaidBesideAConnectionThatNeedsNoSecret() =
        withImports {
            val vault = fileVault(location)
            vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)

            val run = mm("import", "apis")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertEquals(listOf("added"), run.summary().downloads.map { it.status })
            assertEquals(listOf("credentials file"), run.summary().needsAttention.map { it.subject })
        }

    @Test
    fun aSecretThatAProviderQuotesIsShownAndLoggedNowhere() = quoted(SECRET, "Alice: payments")

    // Taking only the secret out would show it by what is missing.
    @Test
    fun aMessageWithAShortSecretInItIsNotShownAtAll() = quoted("zq7", "why isn't shown")

    private fun quoted(
        secret: String,
        shown: String,
    ): TestResult =
        runTest(timeout = 3.minutes) {
            val folder = TestFolder()
            try {
                val ledger = fileLedgerStore().open(folder.file("test.db").toString())
                ledger.use {
                    it.database.saveImportStrategy("Bank", SECRET_STRATEGY)
                    val vault = fileVault(it.location)
                    vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
                    val connections = Connections(it.database, vault)
                    connections.saveSecrets(connections.register("Alice", "Bank"), mapOf("token" to secret))
                }
                val providers =
                    listOf(
                        HttpTransport { error("Refused the header Bearer $secret") },
                        HttpTransport { HttpReply(401, """{"error":"bad token $secret"}""") },
                    )
                for (provider in providers) {
                    val log = folder.file("mm.log")
                    val run =
                        TestCli(http = provider, logFile = log).run(
                            "--db",
                            ledger.location,
                            "--verbose",
                            "import",
                            "apis",
                            env = mapOf(Console.VAULT_PASSWORD_ENV to TEST_VAULT_PASSWORD),
                        )

                    assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
                    assertFalse(secret in run.stdout, run.stdout)
                    assertFalse(secret in run.stderr, run.stderr)
                    if (SystemFileSystem.exists(log)) assertFalse(secret in readText(log), readText(log))
                    assertContains(run.stderr, shown)
                }
            } finally {
                folder.delete()
            }
        }

    @Test
    fun ctrlCDuringAnImportExitsWith130AndLeavesTheDatabaseClosedAndKept() =
        runTest(timeout = 3.minutes) {
            val folder = TestFolder()
            try {
                val ledger = fileLedgerStore().open(folder.file("test.db").toString())
                ledger.use {
                    it.database.saveImportStrategy("Bank", API_STRATEGY)
                    Connections(it.database, inMemoryCredentialVault()).register("Alice", "Bank")
                }
                var interrupt: () -> Unit = {}
                val opened = mutableListOf<Ledger>()
                val files = fileLedgerStore()
                val store =
                    object : LedgerStore by files {
                        override suspend fun open(location: String): Ledger = files.open(location).also { opened += it }
                    }
                val cli =
                    TestCli(
                        http =
                            HttpTransport {
                                interrupt()
                                awaitCancellation()
                            },
                        store = store,
                        interrupts =
                            Interrupts { _, onInterrupt ->
                                interrupt = onInterrupt
                                AutoCloseable {}
                            },
                    )

                val run = cli.run("--db", ledger.location, "import", "apis")

                assertEquals(ExitCodes.INTERRUPTED, run.exitCode, run.stderr)
                assertEquals("", run.stdout)
                assertTrue(opened.single().isClosed)
                assertTrue(files.exists(ledger.location))
                files.open(ledger.location).use { assertTrue(it.mark().isNotEmpty()) }
            } finally {
                folder.delete()
            }
        }

    @Test
    fun readingAgainKeepsTheBalancesAndWritesOnlyWhatChanged() =
        withImports {
            mm("import", "dirs")
            val before = balances()

            val same = mm("import", "read-again")
            fileLedgerStore().open(location).use { there -> there.database.saveImportStrategy("Statements", fileStrategy("Second")) }
            val changed = mm("import", "read-again", "--dir", "statements")

            assertEquals(ExitCodes.OK, same.exitCode, same.stderr)
            assertEquals(listOf("unchanged"), same.summary().files.map { it.status })
            assertEquals(ExitCodes.OK, changed.exitCode, changed.stderr)
            assertEquals(listOf("changed"), changed.summary().files.map { it.status })
            assertEquals(before, balances())
        }

    @Test
    fun readingAgainWithNothingAddedDoesNothing() =
        withImports {
            val run = mm("import", "read-again")

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertEquals(emptyList(), run.summary().files)
        }

    @Test
    fun readingAgainLeavesAFileWhoseStrategyIsGoneAlone() =
        withImports {
            mm("import", "dirs")
            val before = balances()
            fileLedgerStore().open(location).use { there -> there.database.removeImportStrategy("Statements") }

            val run = mm("import", "read-again")

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertEquals(listOf("noStrategy"), run.summary().files.map { it.status })
            assertEquals(before, balances())
        }

    @Test
    fun anImportIntoADatabaseThatIsBehindTheCloudSaysToDownload() =
        withImports {
            connectToCloud()
            uploadFromAnotherDevice()
            mm("status", "--check")

            val run = mm("import", "dirs")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertContains(run.stderr, "mm download")
            assertEquals("", run.stdout)
        }
}

private const val IMPORT_GOLDEN =
    """
    {
        "schemaVersion": 2,
        "data": {
            "folders": [
                {
                    "folder": "Statements",
                    "status": "changed"
                }
            ],
            "files": [
                {
                    "folder": "Statements",
                    "file": "statement.csv",
                    "status": "added",
                    "new": 1,
                    "changed": 0,
                    "gone": 0,
                    "same": 0,
                    "unreadRows": 0
                }
            ],
            "downloads": [],
            "transactions": {
                "made": 1,
                "changed": 0,
                "removed": 0
            },
            "suggestions": {
                "matches": 0,
                "accounts": 0
            },
            "needsAttention": [
                {
                    "kind": "file",
                    "subject": "Statements/unknown.csv",
                    "reason": "No strategy fits this file"
                }
            ]
        }
    }
    """.trimIndent()
