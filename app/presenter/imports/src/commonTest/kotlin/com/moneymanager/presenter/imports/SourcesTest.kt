package com.moneymanager.presenter.imports

import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.Ledger
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.query.SourceState
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HEADING = "TransactionDate,Description,Value,AccountBalance,AccountName,AccountNumber"

internal fun statement(
    name: String,
    vararg rows: String,
) = SourceFile(name, (listOf(HEADING) + rows).joinToString("\n").encodeToByteArray())

internal val SAVINGS =
    statement(
        "savings.csv",
        "20260901,Opening deposit,1000.00,1000.00,Saver,10000001",
        "20261001,Interest,3.00,1003.00,Saver,10000001",
    )

private val noFolders: suspend (String) -> ImportFileSource = { error("No folders") }

internal fun PageAction?.press() = assertNotNull(this).run()

internal class Sources(
    val ledger: Ledger,
    scope: CoroutineScope,
    val vault: CredentialVault,
    http: HttpTransport,
) {
    val pages = SourcePages(ledger.database) { TEST_DEVICE }
    val runs =
        Runs(
            ledger,
            { TEST_DEVICE },
            TaskManager(scope),
            Outside(vault, { http }) { device ->
                FolderScanner(ledger.database, noFolders, noFolders, device)
            },
        )

    /** Starts [what] and waits for the report it ends in. */
    suspend fun report(what: () -> Unit): ReportView {
        val before = runs.state.value
        what()
        val next = runs.state.first { it !== before && it !is RunState.Working }
        return (next as? RunState.Shown)?.view ?: error("No report: $next")
    }
}

internal fun sources(
    http: HttpTransport = HttpTransport { error("No server in this test") },
    test: suspend Sources.() -> Unit,
) = runTest {
    val ledgers = testLedgers()
    val ledger = ledgers.store.open(ledgers.location)
    try {
        withTasks { Sources(ledger, it, unlockedCredentialVault(), http).test() }
    } finally {
        ledger.close()
        ledgers.delete()
    }
}

/**
 * Gives [block] a scope for tasks, and stops them before it returns. A task that has said what came of it may not quite
 * be over, and runs on another thread: a native program crashes if the database closes under it.
 */
internal suspend fun TestScope.withTasks(block: suspend (CoroutineScope) -> Unit) {
    val job = Job(backgroundScope.coroutineContext.job)
    try {
        block(CoroutineScope(backgroundScope.coroutineContext + job))
    } finally {
        job.cancelAndJoin()
    }
}

class SourcesTest {
    @Test
    fun `a file is reported before it is added and can be undone after`() =
        sources {
            val before = report { runs.addFiles(listOf(SAVINGS)) }
            assertEquals("What this will do", before.title)
            assertTrue(before.sections.any { it.title == "2 payments are added" }, before.toString())
            assertEquals(
                "1,003",
                before.balances
                    .single()
                    .amount.number,
            )
            assertTrue(pages.list().sources.all { it.state == SourceState.NOT_ADDED })

            val after = report { before.confirm.press() }
            assertEquals("What this did", after.title)
            val added = pages.list().sources.single()
            assertEquals(SourceState.IN_USE, added.state)
            val page = assertNotNull(pages.source(added.id))
            assertEquals("2 payments. 2 of them nobody else says", page.answer)
            val rows = pages.rows(added.id, 10)
            assertEquals(2, rows.count { it.transaction != null })
            assertTrue(rows.first().values.any { it == "Description" to "Opening deposit" }, rows.toString())

            val undone = report { after.undo.press() }
            assertEquals("What undoing it did", undone.title)
            assertEquals(
                SourceState.REMOVED,
                pages
                    .list()
                    .sources
                    .single()
                    .state,
            )
        }

    @Test
    fun `a file that does not account for what it says was held is unreconciled`() =
        sources {
            val file = statement("later.csv", "20261001,Interest,3.00,1003.00,Saver,10000001")
            val view = report { runs.addFiles(listOf(file)) }
            assertTrue(
                view.balances
                    .single()
                    .says
                    .startsWith("Unreconciled with the statement"),
                view.toString(),
            )
            report { view.confirm.press() }

            val page =
                assertNotNull(
                    pages.source(
                        pages
                            .list()
                            .sources
                            .single()
                            .id,
                    ),
                )
            assertTrue(page.verdict.any { it.says.endsWith("is unreconciled") }, page.verdict.toString())
        }

    @Test
    fun `not now leaves the database as it was and keeps what arrived`() =
        sources {
            val view = report { runs.addFiles(listOf(SAVINGS)) }
            view.dismiss.run()

            assertEquals(RunState.Idle, runs.state.value)
            assertEquals(1, waitingCount(pages.list()))
        }

    @Test
    fun `what was not added can be read again and added later`() =
        sources {
            report { runs.addFiles(listOf(SAVINGS)) }.dismiss.run()
            val kept = pages.list().sources.single()

            val view = report { runs.readAgain(setOf(kept.key)) }
            report { view.confirm.press() }

            assertEquals(
                SourceState.IN_USE,
                pages
                    .list()
                    .sources
                    .single()
                    .state,
            )
        }

    @Test
    fun `a source is removed and restored after its report`() =
        sources {
            val view = report { runs.addFiles(listOf(SAVINGS)) }
            report { view.confirm.press() }
            runs.dismiss()
            val key =
                pages
                    .list()
                    .sources
                    .single()
                    .key

            val removing = report { runs.remove(setOf(key)) }
            assertEquals("What removing it will do", removing.title)
            assertTrue(removing.sections.any { it.title == "2 payments disappear" }, removing.toString())
            report { removing.confirm.press() }
            assertEquals(listOf("Removed"), sourceGroups(pages.list()).map { it.title })

            runs.dismiss()
            val restoring = report { runs.restore(setOf(key)) }
            report { restoring.confirm.press() }
            assertEquals(
                SourceState.IN_USE,
                pages
                    .list()
                    .sources
                    .single()
                    .state,
            )
        }

    @Test
    fun `a file nothing reads stands out and is left out`() =
        sources {
            val view = report { runs.addFiles(listOf(SAVINGS, SourceFile("notes.bin", byteArrayOf(1, 2, 3)))) }

            assertTrue(view.needs, view.toString())
            val question = view.questions.single()
            assertTrue("notes.bin" in question.title, question.title)
            val without = report { question.answers.last().run() }
            assertTrue(without.questions.isEmpty())
            assertNull(without.undo)
        }

    @Test
    fun `adding the same file again says that nothing is new`() =
        sources {
            val view = report { runs.addFiles(listOf(SAVINGS)) }
            report { view.confirm.press() }
            runs.dismiss()

            runs.addFiles(listOf(SAVINGS))
            val last = runs.state.first { it !is RunState.Working && it != RunState.Idle }

            assertEquals(RunState.Message("Nothing is new"), last)
        }
}
