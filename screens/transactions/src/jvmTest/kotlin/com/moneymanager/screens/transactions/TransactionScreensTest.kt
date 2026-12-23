package com.moneymanager.screens.transactions

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.transactions.TransactionPages
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.screens.why.WhyScreens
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

class TransactionScreensTest {
    @Test
    fun `a payment is changed on its form from the list and the save can be undone`(): Unit =
        runBlocking {
            withInMemoryLedger { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                // A ledger in memory has one connection, so everything reads and saves on the thread that asks.
                val scope = CoroutineScope(Dispatchers.Unconfined)
                var later = NOW.toEpochMilliseconds()
                val stamp = { Instant.fromEpochMilliseconds(++later).onTestDevice() }
                val pages = TransactionPages(database, stamp, scope, dispatcher = Dispatchers.Unconfined)
                val transactions = TransactionScreens(pages) { LocalDate(2026, 12, 20) }
                val changes = MutableStateFlow("0")
                runComposeUiTest {
                    setContent {
                        AppFrame(
                            listOf(transactions, WhyScreens(WhyPages(database, stamp), transactions)),
                            opensWith = Place.TRANSACTIONS,
                            changes = changes,
                        )
                    }
                    waitForText("transactions")
                    onAllNodesWithText("Garden Centre", substring = true).onFirst().performClick()
                    waitForText("It didn't happen")
                    onNodeWithText("Change").performClick()
                    waitForText("Change the payment")
                    waitForText("Add a detail")
                    onNode(hasSetTextAction() and hasText("Plants", substring = true)).performTextReplacement("Seeds")
                    onNodeWithText("Save").performScrollTo().performClick()

                    waitForText("Undo")
                    waitUntil(timeoutMillis = 30_000) { !pages.saves.state.value.busy }
                    changes.value = "1"
                    waitForText("Seeds")
                }
                scope.cancel()
            }
        }
}
