package com.moneymanager.ui.audit

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importer.createCategory
import com.moneymanager.presenter.core.Place
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.di.withTestGraph
import com.moneymanager.ui.components.LocalWriteLock
import com.moneymanager.ui.foundation.AppFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.open(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

class HistoryScreensTest {
    private fun app(
        sample: Boolean = true,
        locked: String? = null,
        seed: suspend (LedgerDatabase, ChangeStamp) -> Unit = { _, _ -> },
        test: ComposeUiTest.() -> Unit,
    ) {
        runBlocking {
            withTestGraph(NOW) { database ->
                if (sample) generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                seed(database, NOW.onTestDevice())
                val screens =
                    HistoryScreens(history, changes, CoroutineScope(Dispatchers.Unconfined))
                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(LocalWriteLock provides locked) { AppFrame(listOf(screens), Place.HISTORY) }
                    }
                    test()
                }
            }
        }
    }

    @Test
    fun `history can apply and clear an open ended date filter`() =
        app {
            open("More")
            open("Dates")
            open("Through")
            onNode(hasText(" 15,", substring = true) and hasClickAction()).performClick()
            open("Apply")
            waitForText("To 15 ")

            open("More")
            open("Dates")
            open("Clear")
            onAllNodesWithText("To 15 ", substring = true).assertCountEquals(0)
        }

    @Test
    fun `a change leads to its page and undoing shows what will happen first`() =
        app {
            open("payments a category")
            waitForText("have the category")
            open("Undo")
            waitForText("What undoing it will do")
            open("Cancel")
            waitForText("Only what I did")
        }

    @Test
    fun `undo is shown and can not be chosen in a locked database`() =
        app(locked = "The cloud has newer changes") {
            open("payments a category")
            waitForText("have the category")
            waitForText("Undo")
            onNode(hasText("Undo") and hasClickAction()).assertIsNotEnabled()
        }

    @Test
    fun `the categories of a change can be opened`() =
        app(sample = false, seed = { database, stamp -> database.createCategory("Pets", null, stamp) }) {
            open("You added a category")
            open("Categories")
            waitForText("Added a category: Pets")
            onNode(hasText("Added a category: Pets", substring = true) and hasClickAction()).assertExists()
        }

    @Test
    fun `before anything happens it says what will be listed`() =
        app(sample = false) {
            waitForText("What you add and change is listed here")
        }
}
