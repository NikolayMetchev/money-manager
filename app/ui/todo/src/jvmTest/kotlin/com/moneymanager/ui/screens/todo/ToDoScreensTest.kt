package com.moneymanager.ui.screens.todo

import androidx.compose.ui.semantics.SemanticsActions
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.folderAccountForPath
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.requireSaved
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.di.unlockedVault
import com.moneymanager.test.di.withTestGraph
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.screens.importdirectory.SourceScreens
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.io.path.createDirectory
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import com.moneymanager.domain.model.Place as SourcePlace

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

    @Test
    fun `a review that failed is listed and can be discarded`() {
        runBlocking {
            withTestGraph(NOW) {
                val pages = toDo
                val sourceScreens = SourceScreens(sources, runs, unlockedVault())
                runs.reviews.prepareEdit("Change the owner", { SaveOutcome.Refused("It is locked") }, {})
                runComposeUiTest {
                    setContent { AppFrame(listOf(ToDoScreens(pages, toDoSaves, runs), sourceScreens), Place.TO_DO) }
                    waitForText("It is locked")
                    onAllNodesWithText("Change the owner").onFirst().performClick()
                    waitForText("Prepare again")
                    onNodeWithText("Discard").performClick()
                    waitUntil(timeoutMillis = 30_000) {
                        runs.reviews.entries.value
                            .isEmpty()
                    }
                }
            }
        }
    }

    @Test
    fun `choosing an account prepares a report before applying the answer`() {
        runBlocking {
            withTestGraph(NOW) { database ->
                database.nameOfTwoAccounts(person = true)
                database.createEntity(EntityKind.ACCOUNT, "Revolut", NOW.onTestDevice())
                val pages = toDo
                val question = "Which account is Jo Bloggs?"
                runComposeUiTest {
                    setContent { AppFrame(listOf(ToDoScreens(pages, toDoSaves, runs)), Place.TO_DO) }
                    waitForText(question)
                    onAllNodesWithText(question).onFirst().performClick()
                    scrollTo("Revolut")
                    onNodeWithText("Revolut").performClick()
                    scrollTo("Continue")
                    onNodeWithText("Continue").performClick()
                    waitUntil(timeoutMillis = 30_000) {
                        runs.reviews.entries.value.values
                            .singleOrNull()
                            ?.state is RunState.Shown
                    }
                }
                val report =
                    (
                        runs.reviews.entries.value.values
                            .single()
                            .state as RunState.Shown
                    ).view
                val payments = report.sections.filter { it.key in setOf("added", "changed") }.flatMap { it.rows }
                assertTrue(payments.any { "Revolut" in it.about }, report.toString())
                val before = pages.list(emptySet()).groups.flatMap { it.lines }
                assertTrue(before.any { it.title == question })
                assertNotNull(report.confirm).run()
                runs.reviews.entries.first { it.values.single().applied }
                val after = pages.list(emptySet()).groups.flatMap { it.lines }
                assertTrue(after.none { it.title == question })
            }
        }
    }

    @Test
    fun `giving some payments to an account prepares a report before applying`() {
        runBlocking {
            withTestGraph(NOW) { database ->
                database.nameOfTwoAccounts(person = true)
                val pages = toDo
                val question = "Which account is Jo Bloggs?"
                runComposeUiTest {
                    setContent { AppFrame(listOf(ToDoScreens(pages, toDoSaves, runs)), Place.TO_DO) }
                    waitForText(question)
                    onAllNodesWithText(question).onFirst().performClick()
                    scrollTo("Paid from statement.csv (55)")
                    onNodeWithText("Paid from statement.csv (55)").performClick()
                    scrollTo("Those ticked are")
                    onNode(hasSetTextAction() and hasContentDescription("Those ticked are")).performTextInput("Joint")
                    waitForText("+ New account: Joint")
                    onNodeWithText("+ New account: Joint").performClick()
                    scrollTo("Give 55 payments to Joint")
                    // It ends up at the very edge of the window, where a touch can miss it.
                    onNodeWithText("Give 55 payments to Joint").performSemanticsAction(SemanticsActions.OnClick)
                    waitUntil(timeoutMillis = 30_000) {
                        runs.reviews.entries.value.values
                            .singleOrNull()
                            ?.state is RunState.Shown
                    }
                }
                val report =
                    (
                        runs.reviews.entries.value.values
                            .single()
                            .state as RunState.Shown
                    ).view
                val before = pages.list(emptySet()).groups.flatMap { it.lines }
                assertTrue(before.any { it.title == question })
                assertNotNull(report.confirm).run()
                runs.reviews.entries.first { it.values.single().applied }
                val after = pages.list(emptySet()).groups.flatMap { it.lines }
                assertTrue(after.none { it.title == question })
            }
        }
    }

    private fun splitting(
        person: Boolean,
        test: ComposeUiTest.(ToDoPages) -> Unit,
    ) {
        runBlocking {
            withTestGraph(NOW) { database ->
                database.nameOfTwoAccounts(person)
                val pages = toDo
                runComposeUiTest {
                    setContent { AppFrame(listOf(ToDoScreens(pages, toDoSaves)), Place.TO_DO) }
                    waitForText("Which account is Jo Bloggs?")
                    onAllNodesWithText("Which account is Jo Bloggs?").onFirst().performClick()
                    test(pages)
                }
            }
        }
    }

    @Test
    fun `some payments of a person's name are given to a new account`() =
        splitting(person = true) { pages ->
            scrollTo("Paid from statement.csv (55)")
            onNodeWithText("Paid from statement.csv (55)").performClick()
            scrollTo("Show more of 5")
            onNodeWithText("Show more of 5").performClick()
            scrollTo("Those ticked are")
            onNode(hasSetTextAction() and hasContentDescription("Those ticked are")).performTextInput("Joint")
            waitForText("+ New account: Joint")
            onNodeWithText("+ New account: Joint").performClick()
            scrollTo("Give 55 payments to Joint")
            // It ends up at the very edge of the window, where a touch can miss it.
            onNodeWithText("Give 55 payments to Joint").performSemanticsAction(SemanticsActions.OnClick)
            // The save is made off the screen's own thread, so what it left is read rather than waited for on screen.
            waitUntil(timeoutMillis = 30_000) {
                runBlocking { pages.list(emptySet()).groups.flatMap { it.lines } }.none { it.title == "Which account is Jo Bloggs?" }
            }
        }

    @Test
    fun `a name that is nobody's is split only when asked`() =
        splitting(person = false) {
            scrollTo("Only some of these are one account …")
            onNodeWithText("Only some of these are one account …").performClick()
            waitForText("Give some of them to an account")
        }

    /** A name that two accounts have, with 55 payments to it, and a person of that name if [person]. */
    private suspend fun LedgerDatabase.nameOfTwoAccounts(person: Boolean) {
        val at = NOW.onTestDevice()
        if (person) createEntity(EntityKind.PERSON, "Jo Bloggs", at)
        repeat(2) { createEntity(EntityKind.ACCOUNT, "Jo Bloggs", at) }
        val rows = (1..55).toList()

        fun line(
            account: String,
            amount: Int,
            row: Int,
        ) = ImportLine(
            Standing.Claimed,
            LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
            AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
            BigDecimal(amount.toString()),
            setOf(SourceRow(0, row)),
            listOf(SourcePlace.Cell(0, row, 0)),
        )
        val records =
            rows.map {
                ImportRecord(
                    EventTime.DateOnly(LocalDate(2026, 11, 1)),
                    "Movement $it",
                    lines = listOf(line("Current", -it, it), line("Jo Bloggs", it, it)),
                )
            }
        val file =
            FileBatch(
                "statement.csv",
                rows.associate { SourceRow(0, it) to listOf("Movement $it") },
                ImportBatch(SourceKey("statement"), producedAt = NOW, reading = Reading("Bank"), records = records),
                "statement".encodeToByteArray(),
            )
        applyRequest(ImportRequest(listOf(file), at)).requireSaved()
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
