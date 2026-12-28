package com.moneymanager.importdirectory

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.Device
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private fun strategy(
    name: String,
    description: String = name,
) = """
    {"name":"$name","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[{"then":{
      "time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
      "description":"$description",
      "lines":{"own":{"is":"own","account":{"name":"Current"},"asset":{"currency":"GBP"},"amount":"{Amount}"},
               "other":{"is":"claimed","account":{"name":"Shop"}}}
    }}]}
    """.trimIndent()

private val PAYMENT = SourceFile("may.csv", "Date,Amount\n2026-05-01,-5\n".encodeToByteArray())
private val SECOND = SourceFile("june.csv", "Date,Amount\n2026-06-01,-7\n".encodeToByteArray())
private val UNKNOWN = SourceFile("odd.csv", "Foo,Bar\n1,2\n".encodeToByteArray())

class AddingTest {
    @Test
    fun `files added together are one report and one change and an answer reads only its file`() =
        adding { database, run ->
            database.saveImportStrategy("First", strategy("First"))
            database.saveImportStrategy("Second", strategy("Second"))
            val prepared = inTask { run.prepareFiles(it, listOf(PAYMENT, SECOND, UNKNOWN)) }
            // Two strategies fit both statements, so a person is asked.
            val [first, second] = prepared.questions.filter { it.reading is FileReading.Several }
            assertEquals(3, prepared.questions.size)
            assertNull(run.preview(prepared, Replaced.ASK).report)

            val answered = run.answer(run.answer(prepared, first, strategy = "First"), second, strategy = "Second")

            assertEquals(listOf("odd.csv"), answered.questions.map { it.path })
            assertIs<FileReading.NotRecognised>(answered.questions.single().reading)
            val changes =
                database.read.ledgerQueries
                    .changes()
                    .awaitAsList()
            val previewed = run.preview(answered, Replaced.ASK)
            val report = checkNotNull(previewed.report)
            assertEquals(2, report.transactionsMade.size)
            assertEquals(
                changes,
                database.read.ledgerQueries
                    .changes()
                    .awaitAsList(),
            )
            assertEquals(RequestStatus.SAVED, run.confirm(previewed)?.status)
            assertEquals(
                changes.size + 1,
                database.read.ledgerQueries
                    .changes()
                    .awaitAsList()
                    .size,
            )
            val outcome = run.outcome()
            assertEquals(listOf("may.csv", "june.csv"), outcome.files.map { it.file })
            assertEquals(listOf("odd.csv"), outcome.attention.map { it.subject })
        }

    @Test
    fun `two files of one name that each ask something are both asked about`() =
        adding { database, run ->
            database.saveImportStrategy("First", strategy("First"))
            val one = SourceFile("odd.csv", "a,b\n1,2\n".encodeToByteArray())
            val other = SourceFile("odd.csv", "c,d\n3,4\n".encodeToByteArray())

            val first = inTask { run.prepareFiles(it, listOf(one)) }
            val second = inTask { run.prepareFiles(it, listOf(other)) }
            val again = inTask { run.prepareFiles(it, listOf(one)) }

            assertEquals(2, (first + second + again).questions.size)
        }

    @Test
    fun `a file that is left out is not added`() =
        adding { database, run ->
            database.saveImportStrategy("First", strategy("First"))
            val prepared = inTask { run.prepareFiles(it, listOf(PAYMENT, SECOND)) }
            val june = checkNotNull(run.preview(prepared, Replaced.ASK).report).sources.single { it.name == "june.csv" }

            val previewed = run.preview(prepared.leavingOut(june.source), Replaced.ASK)

            assertEquals(1, previewed.report?.transactionsMade?.size)
        }

    @Test
    fun `stored files are read again by strategy and only what changed is written`() =
        adding { database, run ->
            database.saveImportStrategy("First", strategy("First"))
            run.confirm(run.preview(inTask { run.prepareFiles(it, listOf(PAYMENT)) }, Replaced.ASK))
            database.saveImportStrategy("First", strategy("First", description = "Changed"))

            val none = inTask { run.prepareReadAgain(it, strategy = "Other") }
            val changed = inTask { run.prepareReadAgain(it, strategy = "First") }

            assertNull(run.preview(none, Replaced.ASK).report)
            val report = checkNotNull(run.preview(changed, Replaced.ASK).report)
            assertEquals(
                "Changed",
                report.differences
                    .single()
                    .after
                    ?.description,
            )
            assertEquals(
                "First",
                report.differences
                    .single()
                    .before
                    ?.description,
            )
        }

    private fun adding(test: suspend (LedgerDatabase, ImportRun) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database, ImportRun.on(database, Device("2".repeat(32), "Laptop")))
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
