package com.moneymanager.cli

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.readFile
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.files.writeText
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.test.database.onTestDevice
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val DEVICE = "22222222222222222222222222222222"

/** A file of the built-in Santander strategy, which doesn't say whose account it is. */
private const val QIF =
    """
    !Type:Bank
    D27/03/2021
    T-7.32
    PCARD PAYMENT TO VANGUARD,7.32 GBP, RATE 1.00/GBP ON 27-03-2021, 7.32
    ^
    D05/03/2021
    T-5.00
    PMAINTAINING THE ACCOUNT - MONTHLY FEE, 5.00
    ^
    """.trimIndent() + "\n"

private fun dated(
    format: String,
    skip: String? = null,
): String {
    val skipped = skip?.let { """{"if":[{"value":"{Amount}","matches":"^$it$"}],"then":{"skip":"Not wanted"}},""" }.orEmpty()
    return """
        {"name":"Statements","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[$skipped{"then":{
          "time":{"read":"{Date}","formats":["$format"]},
          "description":"Statement",
          "lines":{"own":{"is":"own","account":{"name":"Current"},"asset":{"currency":"GBP"},"amount":"{Amount}"},
                   "other":{"is":"claimed","account":{"name":"Shop"}}}
        }}]}
        """.trimIndent()
}

private fun other(description: String) =
    """
    {"name":"Other","recognise":{"kind":"csv","columns":["Day","Sum"]},"rules":[{"then":{
      "time":{"read":"{Day}","formats":["yyyy-MM-dd"]},
      "description":"$description",
      "lines":{"own":{"is":"own","account":{"name":"Savings"},"asset":{"currency":"GBP"},"amount":"{Sum}"},
               "other":{"is":"claimed","account":{"name":"Bank"}}}
    }}]}
    """.trimIndent()

private const val TWO_ROWS =
    """
    Date,Amount
    2026-05-01,-5
    2026-05-02,-9
    """.trimIndent() + "\n"

private suspend fun LedgerDatabase.folderFor(
    path: String,
    account: String? = null,
) {
    val id = account?.let { createEntity(EntityKind.ACCOUNT, it, Instant.parse("2026-01-01T00:00:00Z").onTestDevice()) }
    write.importFoldersQueries.registerDevice(DEVICE, "Laptop")
    val device =
        read.importFoldersQueries
            .deviceByInstallation(DEVICE)
            .awaitAsOne()
            .id
    // The native driver only gives the new row's id on the connection that inserted it.
    transaction {
        write.importFoldersQueries.insertFolder("Folder")
        val folder = read.ledgerQueries.lastId().awaitAsOne()
        write.importFoldersQueries.saveLocalFolder(folder, device, path)
        id?.let { write.importFoldersQueries.setFolderAccount(folder, "", it) }
    }
}

class ReadAgainTest {
    private fun withDatabase(block: suspend Fixture.(TestFolder) -> Unit): TestResult =
        runTest(timeout = 3.minutes) {
            val folder = TestFolder()
            val files = TestFolder()
            try {
                val ledger = fileLedgerStore().open(folder.file("test.db").toString())
                ledger.close()
                val cli = TestCli()
                cli.settings.putString(INSTALLATION_KEY, """"$DEVICE"""")
                Fixture(cli, ledger.location).block(files)
            } finally {
                files.delete()
                folder.delete()
            }
        }

    private suspend fun Fixture.database(block: suspend (LedgerDatabase) -> Unit) =
        fileLedgerStore().open(location).use { block(it.database) }

    private fun MmRun.summary(): ImportJson =
        kotlinx.serialization.json.Json
            .decodeFromString<Envelope<ImportJson>>(stdout)
            .data

    private fun MmRun.statuses() = summary().files.map { it.file to it.status }.toSet()

    private suspend fun Fixture.ledger(): String = json("accounts") + json("transactions", "--account", "Current")

    @Test
    fun aChosenAccountOfAFolderIsUsedAgainByABuiltInStrategy() =
        withDatabase { files ->
            writeText(files.file("santander.qif"), QIF)
            database { it.folderFor(files.path, account = "Current") }
            assertEquals(ExitCodes.OK, mm("import", "dirs").exitCode)
            val before = ledger()

            val again = mm("import", "read-again")

            assertEquals(ExitCodes.OK, again.exitCode, again.stderr + again.stdout)
            assertEquals(setOf("santander.qif" to "unchanged"), again.statuses())
            assertEquals(before, ledger())
        }

    @Test
    fun theAccountChosenForARequestIsRecordedWithoutAStoredStrategy() =
        withDatabase { _ ->
            val chosen = AccountRecord(listOf(Fact("Current")), emptyList())
            database {
                val at = Instant.parse("2026-01-01T00:00:00Z")
                val read = readFile(SourceFile("santander.qif", QIF.encodeToByteArray(), chosen), at) as FileReading.Read
                assertEquals(RequestStatus.SAVED, it.applyRequest(ImportRequest(listOf(read.file), at.onTestDevice())).status)
                val source =
                    it.read.filesQueries
                        .filesToReadAgain(with_kept = 1L)
                        .awaitAsList()
                        .single()
                        .source_id
                val account =
                    it.read.strategiesQueries
                        .chosenAccount(source)
                        .awaitAsList()
                        .single()
                assertEquals(
                    "Current",
                    it.read.entitiesQueries
                        .entityName(account)
                        .awaitAsOne(),
                )
            }
            val before = ledger()

            val again = mm("import", "read-again")

            assertEquals(ExitCodes.OK, again.exitCode, again.stderr + again.stdout)
            assertEquals(setOf("santander.qif" to "unchanged"), again.statuses())
            assertEquals(before, ledger())
        }

    @Test
    fun aFileWhoseRowsNoLongerReadIsHeldAndTheOthersAreSaved() =
        withDatabase { files ->
            writeText(files.file("statement.csv"), TWO_ROWS)
            writeText(files.file("other.csv"), "Day,Sum\n2026-05-03,-1\n")
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd"))
                it.saveImportStrategy("Other", other("First"))
                it.folderFor(files.path)
            }
            mm("import", "dirs")
            val before = ledger()
            database {
                it.saveImportStrategy("Statements", dated("dd/MM/yyyy"))
                it.saveImportStrategy("Other", other("Second"))
            }

            val again = mm("import", "read-again")

            assertEquals(ExitCodes.NEEDS_ATTENTION, again.exitCode, again.stderr + again.stdout)
            assertEquals(setOf("statement.csv" to "held", "other.csv" to "changed"), again.statuses())
            assertEquals(0, again.summary().transactions.removed)
            assertContains(again.summary().needsAttention.map { it.subject }, "statement.csv")
            assertEquals(before, ledger())
        }

    @Test
    fun aRuleThatNowSkipsARowRemovesItsTransaction() =
        withDatabase { files ->
            writeText(files.file("statement.csv"), TWO_ROWS)
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd"))
                it.folderFor(files.path)
            }
            mm("import", "dirs")
            database { it.saveImportStrategy("Statements", dated("yyyy-MM-dd", skip = "-9")) }

            val again = mm("import", "read-again", "--dir", "Folder")

            assertEquals(ExitCodes.OK, again.exitCode, again.stderr + again.stdout)
            assertEquals(1, again.summary().transactions.removed, again.stdout)
            assertEquals(listOf(1), again.summary().files.map { it.gone })
        }

    @Test
    fun aRuleThatNowSkipsARowAPersonCorrectedWaits() =
        withDatabase { files ->
            writeText(files.file("statement.csv"), TWO_ROWS)
            writeText(files.file("other.csv"), "Day,Sum\n2026-05-03,-1\n")
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd"))
                it.saveImportStrategy("Other", other("First"))
                it.folderFor(files.path)
            }
            mm("import", "dirs")
            database {
                // The record of the row of -9.
                val record =
                    it.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList()
                        .map { match -> match.record_id }
                        .first { id ->
                            it.read.ledgerQueries
                                .recordLines(id)
                                .awaitAsList()
                                .any { line -> line.amount.trimStart('-').startsWith("9") }
                        }
                val at = Instant.parse("2026-01-01T00:00:00Z").onTestDevice()
                val correction = RequestDecision.CorrectDescription(record, "Lunch")
                assertEquals(RequestStatus.SAVED, it.applyRequest(ImportRequest(time = at, decisions = listOf(correction))).status)
            }
            val before = ledger()
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd", skip = "-9"))
                it.saveImportStrategy("Other", other("Second"))
            }

            val again = mm("import", "read-again")

            assertEquals(ExitCodes.NEEDS_ATTENTION, again.exitCode, again.stderr + again.stdout)
            assertEquals(setOf("statement.csv" to "held", "other.csv" to "changed"), again.statuses())
            assertContains(again.summary().needsAttention.map { it.kind to it.subject }, "waits" to "statement.csv")
            assertEquals(0, again.summary().transactions.removed)
            assertEquals(before, ledger())
        }

    @Test
    fun aNewVersionThatCannotReadAnotherRowThanTheOldOneIsHeld() =
        withDatabase { files ->
            writeText(files.file("statement.csv"), TWO_ROWS.replace("2026-05-01", "bad"))
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd"))
                it.folderFor(files.path)
            }
            mm("import", "dirs")
            val before = ledger()
            writeText(files.file("statement.csv"), TWO_ROWS.replace("2026-05-02", "bad"))

            val run = mm("import", "dirs", "--replaced", "remove")

            assertEquals(setOf("statement.csv" to "held"), run.statuses(), run.stdout)
            assertEquals(before, ledger())
        }

    @Test
    fun aRowThatNeitherVersionCanReadHoldsNothingBack() =
        withDatabase { files ->
            writeText(files.file("statement.csv"), TWO_ROWS.replace("2026-05-01", "bad"))
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd"))
                it.folderFor(files.path)
            }
            mm("import", "dirs")
            writeText(files.file("statement.csv"), TWO_ROWS.replace("2026-05-01", "bad").replace("-9", "-8"))

            val run = mm("import", "dirs", "--replaced", "remove")

            assertEquals(1, run.summary().transactions.removed, run.stdout)
        }

    @Test
    fun aStoredFileWithUnreadRowsDoesNotTakeThePlaceOfAnother() =
        withDatabase { files ->
            val spoiled = TWO_ROWS.replace("2026-05-02", "bad")
            writeText(files.file("statement.csv"), TWO_ROWS)
            writeText(files.file("other.csv"), spoiled)
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd"))
                it.folderFor(files.path)
            }
            mm("import", "dirs")
            val before = ledger()
            writeText(files.file("statement.csv"), spoiled)

            val run = mm("import", "dirs", "--replaced", "remove")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr + run.stdout)
            assertContains(run.statuses(), "statement.csv" to "held")
            assertEquals(before, ledger())
        }

    @Test
    fun theWaitingSuggestionsAreCountedWhenNothingChanged() =
        withDatabase { files ->
            // Two accounts whose names are nearly the same are a question.
            writeText(files.file("statement.csv"), TWO_ROWS)
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd"))
                it.folderFor(files.path)
                it.createEntity(EntityKind.ACCOUNT, "Joint Savings Account", Instant.parse("2026-01-01T00:00:00Z").onTestDevice())
                it.createEntity(EntityKind.ACCOUNT, "Joint Savings Acount", Instant.parse("2026-01-01T00:00:00Z").onTestDevice())
            }

            val first = mm("import", "dirs").summary().suggestions
            val nothingNew = mm("import", "dirs").summary().suggestions
            val again = mm("import", "read-again").summary().suggestions

            assertEquals(1, first.accounts)
            assertEquals(first, nothingNew)
            assertEquals(first, again)
        }

    @Test
    fun aNewVersionWithARowThatCannotBeReadDoesNotRemoveTheOldTransactions() =
        withDatabase { files ->
            writeText(files.file("statement.csv"), TWO_ROWS)
            database {
                it.saveImportStrategy("Statements", dated("yyyy-MM-dd"))
                it.folderFor(files.path)
            }
            mm("import", "dirs")
            val before = ledger()
            writeText(files.file("statement.csv"), TWO_ROWS.replace("2026-05-02", "not a date"))

            val run = mm("import", "dirs", "--replaced", "remove")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr + run.stdout)
            assertEquals(setOf("statement.csv" to "held"), run.statuses())
            assertEquals(before, ledger())
        }
}
