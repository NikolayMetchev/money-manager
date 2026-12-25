package com.moneymanager.screens.history

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.history.ChangePages
import com.moneymanager.pages.history.HistoryPages
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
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
        test: ComposeUiTest.() -> Unit,
    ) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                if (sample) generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                var later = 0L
                val stamp = { Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice() }
                val screens =
                    HistoryScreens(HistoryPages(database), ChangePages(ledger, stamp), CoroutineScope(Dispatchers.Unconfined))
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), Place.HISTORY) }
                    test()
                }
            }
        }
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
    fun `before anything happens it says what will be listed`() =
        app(sample = false) {
            waitForText("What you add and change is listed here")
        }
}
