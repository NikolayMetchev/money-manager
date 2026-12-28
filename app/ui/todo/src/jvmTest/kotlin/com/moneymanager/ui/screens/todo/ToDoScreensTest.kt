package com.moneymanager.ui.screens.todo

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.folderAccountForPath
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.di.withTestGraph
import com.moneymanager.ui.foundation.AppFrame
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createDirectory
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private const val BANK_FILE =
    """
    {"name":"Bank file","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[{"then":{
      "time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
      "description":"Bought",
      "lines":{"own":{"is":"own","account":"chosen","asset":{"currency":"GBP"},"amount":"{Amount}"},
               "other":{"is":"claimed","account":{"name":"Shop"}}}
    }}]}
    """.trimIndent()

class ToDoScreensTest {
    private fun app(test: ComposeUiTest.() -> Unit) {
        runBlocking {
            withTestGraph(NOW) { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val pages = toDo
                runComposeUiTest {
                    setContent { AppFrame(listOf(ToDoScreens(pages, toDoSaves)), Place.TO_DO) }
                    waitForText("Not settled yet")
                    test()
                }
            }
        }
    }

    private fun ComposeUiTest.openFirstQuestion() {
        onAllNodes(hasText("What was the", substring = true) and hasClickAction()).onFirst().performClick()
        waitForText("None had one")
    }

    private fun ComposeUiTest.scrollTo(text: String) {
        // What a page says is read off the main thread, so there may be nothing to scroll to yet.
        waitUntil(timeoutMillis = 30_000) {
            runCatching { onAllNodes(hasScrollAction() and hasSetTextAction().not()).onLast().performScrollToNode(hasText(text)) }.isSuccess
        }
    }

    @Test
    fun `a question is opened and put off and found again`() =
        app {
            openFirstQuestion()
            scrollTo("In a week")
            onNodeWithText("In a week").performClick()
            waitForText("Put off")
        }

    @Test
    fun `answering that nothing is missing settles the question`() =
        app {
            openFirstQuestion()
            scrollTo("None had one")
            onNodeWithText("None had one").performClick()
            waitUntil(timeoutMillis = 30_000) {
                onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty() ||
                    onAllNodesWithText("None had one").fetchSemanticsNodes().isEmpty()
            }
        }

    @Test
    fun `a question is put off until a date`() =
        app {
            openFirstQuestion()
            scrollTo("Until a date")
            onNodeWithText("Until a date").performClick()
            scrollTo("Put off")
            onNode(hasSetTextAction() and hasContentDescription("Until")).performTextInput("2027-03-01")
            onAllNodesWithText("Put off").onLast().performClick()
            waitForText("Put off")
        }

    @Test
    fun `files that say no account are named and can be given a new one`() {
        runBlocking {
            withTestGraph(NOW) { database ->
                val names = (1..7).map { "2026/statement$it.csv" }
                val directory = createTempDirectory()
                directory.resolve("2026").createDirectory()
                for ([index, name] in names.withIndex()) {
                    directory.resolve(name).writeText("Date,Amount\n2026-05-0${index + 1},-1\n")
                }
                database.saveImportStrategy("Bank file", BANK_FILE)
                // Added by the app, so that the folder is one of the device that reads it.
                sources.folders.addLocal(directory.toString(), "Statements")
                val folder = database.filesWithNoAccount(names)
                val pages = toDo
                runComposeUiTest {
                    setContent { AppFrame(listOf(ToDoScreens(pages, toDoSaves, runs)), Place.TO_DO) }
                    waitForText("Which account are 7 files for?")
                    onAllNodesWithText("Which account are 7 files for?").onFirst().performClick()
                    scrollTo("Show all 7 files")
                    onNodeWithText("Show all 7 files").performClick()
                    scrollTo("statement7.csv")
                    scrollTo("It is for")
                    onNode(hasSetTextAction() and hasContentDescription("It is for")).performTextInput("Joint")
                    waitForText("+ New account: Joint")
                    onNodeWithText("+ New account: Joint").performClick()
                    scrollTo("Use it for these 7 files only")
                    onNodeWithText("Use it for these 7 files only").performClick()
                    waitUntil(timeoutMillis = 30_000) { runs.state.value is RunState.Shown }
                }
                val report = (runs.state.value as RunState.Shown).view
                assertTrue(report.balances.any { it.account == "Joint" }, report.toString())
                // The choice was for these files, so the folder has no account of its own.
                assertNull(database.folderAccountForPath(folder, "2026/statement1.csv"))
            }
        }
    }

    private suspend fun LedgerDatabase.filesWithNoAccount(names: List<String>): Long {
        val folder =
            read.queriesQueries
                .folderList()
                .awaitAsList()
                .single()
                .id
        for (name in names) {
            write.importFoldersQueries.rememberNotAdded(folder, name, name, "1", "c".repeat(64), "r".repeat(64), ACCOUNT_NOT_CHOSEN)
        }
        return folder
    }
}
