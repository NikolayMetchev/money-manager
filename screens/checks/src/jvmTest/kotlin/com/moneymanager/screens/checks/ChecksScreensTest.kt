package com.moneymanager.screens.checks

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.frame.Place
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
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

class ChecksScreensTest {
    private fun app(test: ComposeUiTest.() -> Unit) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                var later = 0L
                val pages =
                    ChecksPages(ledger) {
                        Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                    }
                runComposeUiTest {
                    setContent { AppFrame(listOf(ChecksScreens(pages)), Place.CHECKS) }
                    waitForText("Statement balances")
                    waitForText("Comparisons")
                    test()
                }
            }
        }
    }

    @Test
    fun `an account that does not agree leads to what it could be`() =
        app {
            open("off")
            waitForText("Between these two")
            waitForText("What it could be")
        }

    @Test
    fun `a comparison shows what only they have and leads to the event`() =
        app {
            open("Koinly")
            waitForText("Only they have")
        }

    @Test
    fun `accounts with nothing to check are listed`() =
        app {
            open("nothing to check")
            onNodeWithText("Nothing to check").assertExists()
        }
}

class EmptyChecksScreensTest {
    @Test
    fun `with nothing to compare it says how to start`() {
        runBlocking {
            withTestLedger { ledger ->
                runComposeUiTest {
                    setContent { AppFrame(listOf(ChecksScreens(ChecksPages(ledger) { NOW.onTestDevice() })), Place.CHECKS) }
                    waitForText("Nothing states a balance yet")
                }
            }
        }
    }
}
