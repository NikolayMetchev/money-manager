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
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.presenter.todo.ToDoSaves
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.foundation.AppFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

class ToDoScreensTest {
    private fun app(test: ComposeUiTest.() -> Unit) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                var later = 0L
                val pages =
                    ToDoPages(ledger, { LocalDate(2026, 12, 20) }) {
                        Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                    }
                val scope = CoroutineScope(Dispatchers.Default)
                runComposeUiTest {
                    setContent { AppFrame(listOf(ToDoScreens(pages, ToDoSaves(pages, SaveQueues(scope)))), Place.TO_DO) }
                    waitForText("Not settled yet")
                    test()
                }
                scope.coroutineContext.job.cancelAndJoin()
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
}
