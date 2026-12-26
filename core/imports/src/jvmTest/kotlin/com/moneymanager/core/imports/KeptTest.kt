package com.moneymanager.core.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.saveImportStrategy
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.model.Device
import com.moneymanager.core.strategy.Connections
import com.moneymanager.core.strategy.HttpCall
import com.moneymanager.core.strategy.HttpReply
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskScope
import com.moneymanager.test.core.db.testLedgers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
                database.filesQueries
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
            ledger.database.ledgerQueries.renewMark()

            assertEquals(RequestStatus.STALE, run.confirm(previewed)?.status)
            assertEquals(
                emptyList(),
                ledger.database.reportQueries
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
                database.downloadsQueries
                    .downloadsToReadAgain()
                    .awaitAsList()
                    .single()
            assertEquals(false, kept.was_read)
            assertEquals(emptyList(), database.reportQueries.reportTransactions().awaitAsList())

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
                database.downloadsQueries
                    .downloadsToReadAgain()
                    .awaitAsList()
                    .size,
            )
            assertEquals(
                1,
                database.reportQueries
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
                database.reportQueries
                    .reportTransactions()
                    .awaitAsList()
                    .size,
            )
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
