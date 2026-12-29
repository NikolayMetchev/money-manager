package com.moneymanager.importdirectory

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimport.prepareDownloads
import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.Ledger
import com.moneymanager.database.integrityProblems
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.domain.model.Fact
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.addLocalFolder
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.importer.setLibraryBaseline
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.ImportSubfolder
import com.moneymanager.query.SetupQueries
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskScope
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

private val DEVICE = Device("3".repeat(32), "Laptop")
private val STATEMENT = SourceFile("may.csv", "Date,Amount\n2026-05-01,-5\n".encodeToByteArray())

private fun csv() =
    """
    {"name":"Bank file","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[{"then":{
      "time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
      "description":"Bought",
      "lines":{"own":{"is":"own","account":{"name":"Current"},"asset":{"currency":"GBP"},"amount":"{Amount}"},
               "other":{"is":"claimed","account":{"name":"Shop"}}}
    }}]}
    """.trimIndent()

private fun api(description: String) =
    """
    {"api":{"url":"https://bank.example"},
     "requests":[{"name":"payments","path":"/payments","items":"payments","rules":[{"then":{
       "time":{"read":"{date}","formats":["yyyy-MM-dd"]},
       "description":"$description",
       "lines":{"own":{"is":"own","account":{"name":"Bank"},"asset":{"currency":"GBP"},"amount":"{amount}"},
                "other":{"is":"claimed","account":{"name":"Shop"}}}
     }}]}]}
    """.trimIndent()

private object Statements : ImportFileSource {
    override suspend fun list() = listOf(ImportFileEntry("may.csv", "may.csv", null))

    override suspend fun listSubfolders() = emptyList<ImportSubfolder>()

    override suspend fun download(fileRef: String) = STATEMENT.bytes
}

private object Bank : HttpTransport {
    override suspend fun send(call: HttpCall) = HttpReply(200, """{"payments":[{"id":"p","date":"2026-05-02","amount":"-5"}]}""")
}

class KeptTest {
    @Test
    fun `a file that nothing reads is kept and is read once something can`() =
        running { ledger, run ->
            val database = ledger.database
            val prepared = inTask { run.prepareFiles(it, listOf(STATEMENT)) }
            assertEquals(1, prepared.questions.size)
            assertEquals(
                1,
                database.read.filesQueries
                    .filesToReadAgain(with_kept = 1L)
                    .awaitAsList()
                    .size,
            )
            assertTrue(inTask { run.prepareReadAgain(it) }.isEmpty)

            database.saveImportStrategy("Bank file", csv())
            val source = prepared.questions.single().path
            assertEquals("may.csv", source)
            val again = inTask { run.prepareFiles(it, listOf(STATEMENT)) }
            val previewed = run.preview(again, Replaced.ASK)

            assertEquals(1, previewed.report?.transactionsMade?.size)
            assertEquals(RequestStatus.SAVED, run.confirm(previewed)?.status)
            assertEquals(emptyList(), database.integrityProblems())
        }

    @Test
    fun `a confirmation is refused when something was saved since the preview`() =
        running { ledger, run ->
            ledger.database.saveImportStrategy("Bank file", csv())
            val previewed = run.preview(inTask { run.prepareFiles(it, listOf(STATEMENT)) }, Replaced.ASK)
            ledger.database.setLibraryBaseline("Strategy", "checksum")

            assertEquals(RequestStatus.STALE, run.confirm(previewed)?.status)
            assertEquals(
                emptyList(),
                ledger.database.read.reportQueries
                    .reportTransactions()
                    .awaitAsList(),
            )
        }

    @Test
    fun `a download is kept before it is added and is read again without asking the provider`() =
        running { ledger, run ->
            val database = ledger.database
            database.saveImportStrategy("Bank", api("Bought"))
            val vault = unlockedCredentialVault()
            Connections(database, vault).register("Alice", "Bank")
            val prepared = inTask { run.prepareDownloads(it, vault, Bank, setOf("Bank"), full = false) }
            val kept =
                database.read.downloadsQueries
                    .downloadsToReadAgain()
                    .awaitAsList()
                    .single()
            assertEquals(false, kept.was_read)
            assertEquals(
                emptyList(),
                database.read.reportQueries
                    .reportTransactions()
                    .awaitAsList(),
            )

            assertEquals(RequestStatus.SAVED, run.confirm(run.preview(prepared, Replaced.ASK))?.status)
            assertNull(run.preview(inTask { run.prepareReadAgain(it, strategy = "Other") }, Replaced.ASK).report)

            database.saveImportStrategy("Bank", api("Changed"))
            val again = run.preview(inTask { run.prepareReadAgain(it) }, Replaced.ASK)
            assertEquals(
                "Changed",
                again.report
                    ?.differences
                    ?.single()
                    ?.after
                    ?.description,
            )
            assertEquals(RequestStatus.SAVED, run.confirm(again)?.status)
            assertEquals(
                1,
                database.read.downloadsQueries
                    .downloadsToReadAgain()
                    .awaitAsList()
                    .size,
            )
            assertEquals(
                1,
                database.read.reportQueries
                    .reportTransactions()
                    .awaitAsList()
                    .size,
            )
            assertEquals(emptyList(), database.integrityProblems())
        }

    @Test
    fun `a connection that needs no asking is added at once`() =
        running { ledger, run ->
            val database = ledger.database
            database.saveImportStrategy("Bank", api("Bought"))
            val vault = unlockedCredentialVault()
            val connections = Connections(database, vault)
            connections.setUnasked(connections.register("Alice", "Bank"), true)
            val prepared = inTask { run.prepareDownloads(it, vault, Bank, setOf("Bank"), full = false) }

            val rest = run.addUnasked(prepared)

            assertTrue(rest.isEmpty)
            assertEquals(
                1,
                database.read.reportQueries
                    .reportTransactions()
                    .awaitAsList()
                    .size,
            )
        }

    @Test
    fun `why a connection failed is kept until a download of it goes well`() =
        running { ledger, run ->
            val database = ledger.database
            database.saveImportStrategy("Bank", api("Bought"))
            val vault = unlockedCredentialVault()
            Connections(database, vault).register("Alice", "Bank")
            val failing = HttpTransport { HttpReply(500, "down") }

            inTask { run.prepareDownloads(it, vault, failing, setOf("Bank"), full = false) }
            val kept =
                database.read.strategiesQueries
                    .connectionProblems()
                    .awaitAsList()
                    .single()
            assertEquals("Alice", kept.connection)
            assertTrue("500" in kept.reason, kept.reason)

            inTask { run.prepareDownloads(it, vault, Bank, setOf("Bank"), full = false) }
            assertEquals(
                emptyList(),
                database.read.strategiesQueries
                    .connectionProblems()
                    .awaitAsList(),
            )
        }

    @Test
    fun `a file that says no account waits for one until it is added`() =
        running { ledger, run ->
            val database = ledger.database
            database.saveImportStrategy("Bank file", csv().replace("""{"name":"Current"}""", """"chosen""""))
            val prepared = inTask { run.prepareFiles(it, listOf(STATEMENT)) }
            val waiting =
                database.read.filesQueries
                    .waitingAccountFiles()
                    .awaitAsList()
            assertEquals(listOf("may.csv"), waiting.map { it.name })

            val answered = run.answer(prepared, prepared.questions.single(), account = AccountRecord(listOf(Fact("Current")), emptyList()))
            assertEquals(RequestStatus.SAVED, run.confirm(run.preview(answered, Replaced.ASK))?.status)

            assertEquals(
                emptyList(),
                database.read.filesQueries
                    .waitingAccountFiles()
                    .awaitAsList(),
            )
            assertEquals(emptyList(), database.integrityProblems())
        }

    @Test
    fun `files of a folder are read as the account that is chosen for them`() =
        running { ledger, run ->
            val database = ledger.database
            database.saveImportStrategy("Bank file", csv().replace("""{"name":"Current"}""", """"chosen""""))
            database.addLocalFolder("Statements", "/statements", DEVICE)
            val opened: suspend (String) -> ImportFileSource = { Statements }
            val scanner = FolderScanner(database, opened, opened, DEVICE)
            val folder = SetupQueries(database).folders().single()

            val waiting = inTask { run.prepareFolders(it, scanner, listOf(folder)) }
            run.confirm(run.preview(waiting, Replaced.ASK))
            assertEquals(
                listOf(ACCOUNT_NOT_CHOSEN),
                database.read.queriesQueries
                    .waitingFolderFiles()
                    .awaitAsList()
                    .map { it.reason },
            )

            val account = database.createEntity(EntityKind.ACCOUNT, "Current", ChangeStamp(Clock.System.now(), DEVICE))
            val read = inTask { run.prepareFilesFor(it, scanner, folder, setOf("may.csv"), account to "Current", directory = "") }
            assertEquals(RequestStatus.SAVED, run.confirm(run.preview(read, Replaced.ASK))?.status)

            assertEquals(
                emptyList(),
                database.read.queriesQueries
                    .waitingFolderFiles()
                    .awaitAsList(),
            )
            assertEquals(
                1,
                database.read.reportQueries
                    .reportTransactions()
                    .awaitAsList()
                    .size,
            )
            assertEquals(emptyList(), database.integrityProblems())
        }

    @Test
    fun `a folder that is read again while its report is open lists each file once`() =
        running { ledger, run ->
            val database = ledger.database
            database.saveImportStrategy("Bank file", csv().replace("""{"name":"Current"}""", """"chosen""""))
            database.addLocalFolder("Statements", "/statements", DEVICE)
            val opened: suspend (String) -> ImportFileSource = { Statements }
            val scanner = FolderScanner(database, opened, opened, DEVICE)
            val folder = SetupQueries(database).folders().single()

            val waiting = inTask { run.prepareFolders(it, scanner, listOf(folder)) }
            val account = database.createEntity(EntityKind.ACCOUNT, "Current", ChangeStamp(Clock.System.now(), DEVICE))
            val read = inTask { run.prepareFilesFor(it, scanner, folder, setOf("may.csv"), account to "Current", directory = "") }
            val again = inTask { run.prepareFolders(it, scanner, listOf(folder)) }
            val all = waiting + read + again

            assertEquals(emptyList(), all.questions)
            val previewed = run.preview(all, Replaced.ASK)
            assertEquals(1, previewed.report?.transactionsMade?.size)
            assertEquals(RequestStatus.SAVED, run.confirm(previewed)?.status)
            assertEquals(emptyList(), database.integrityProblems())
        }

    @Test
    fun `a file brought by hand stays when its folder copy changes`() =
        running { ledger, run ->
            val database = ledger.database
            database.saveImportStrategy("Bank file", csv())
            database.addLocalFolder("Statements", "/statements", DEVICE)
            var content = STATEMENT.bytes
            val source =
                object : ImportFileSource {
                    override suspend fun list() = listOf(ImportFileEntry("may.csv", "may.csv", null))

                    override suspend fun listSubfolders() = emptyList<ImportSubfolder>()

                    override suspend fun download(fileRef: String) = content
                }
            val opened: suspend (String) -> ImportFileSource = { source }
            val scanner = FolderScanner(database, opened, opened, DEVICE)
            val folder = SetupQueries(database).folders().single()

            val byHand = inTask { run.prepareFiles(it, listOf(STATEMENT)) }
            val first = inTask { run.prepareFolders(it, scanner, listOf(folder)) }
            content = "Date,Amount\n2026-07-01,-9\n".encodeToByteArray()
            val changed = inTask { run.prepareFolders(it, scanner, listOf(folder)) }

            val previewed = run.preview(byHand + first + changed, Replaced.ASK)
            assertEquals(2, previewed.report?.transactionsMade?.size)
        }

    private fun running(test: suspend (Ledger, ImportRun) -> Unit) =
        runTest {
            val ledgers = testLedgers()
            try {
                ledgers.store.open(ledgers.location).use { test(it, ImportRun.start(it, DEVICE)) }
            } finally {
                ledgers.delete()
            }
        }

    private suspend fun <T> inTask(block: suspend (TaskScope) -> T): T =
        coroutineScope {
            val done = CompletableDeferred<T>()
            TaskManager(this).start("test", "Test", "Starting") {
                runCatching { block(this) }.onSuccess { done.complete(it) }.onFailure { done.completeExceptionally(it) }
                "Done"
            }
            done.await()
        }
}
