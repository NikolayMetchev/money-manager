package com.moneymanager.screens.spending

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.parts.SaveQueues
import com.moneymanager.pages.spending.SpendingPages
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.test.core.db.onTestDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
}

class SpendingScreensTest {
    private val changes = MutableStateFlow("0")

    private fun app(test: ComposeUiTest.() -> Unit) {
        runBlocking {
            withInMemoryLedger { database ->
                generateSampleData(database, SampleSize(200), seed = 1, now = NOW)
                var later = 0L
                val scope = CoroutineScope(Dispatchers.Unconfined)
                val pages =
                    SpendingPages(database, { LocalDate(2026, 12, 20) }, {
                        Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                    }, SaveQueues(scope), dispatcher = Dispatchers.Unconfined)
                runComposeUiTest {
                    setContent { AppFrame(listOf(SpendingScreens(pages)), Place.SPENDING, changes = changes) }
                    waitForText("Went out")
                    test()
                }
                scope.cancel()
            }
        }
    }

    @Test
    fun `a period shows its totals and its categories and can be listed as a table`() =
        app {
            waitForText("Left over")
            waitForText("No category")
            click("As a table")
            waitForText("As a chart")
        }

    @Test
    fun `the payments without a category are given one by who was paid`() =
        app {
            click("No category")
            click("All time")
            waitForText("Accept all suggestions")
            click("Accept all suggestions")
            click("Give these categories")
            waitForText("Saved the suggestions")
        }

    @Test
    fun `the chart steps to another month by its columns`() =
        app {
            waitUntil(timeoutMillis = 30_000) {
                onAllNodesWithContentDescription("November 2026, came in", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            onAllNodes(hasContentDescription("November 2026, came in", substring = true))
                .onFirst()
                .performSemanticsAction(SemanticsActions.OnClick)
            waitForText("November 2026")
        }
}
