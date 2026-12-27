package com.moneymanager.ui.screens.search

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.search.SearchPages
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.foundation.AppFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.press(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

private fun ComposeUiTest.type(words: String) {
    onNode(hasContentDescription("A name, number, amount or file")).performTextInput(words)
}

class SearchScreensTest {
    private fun app(test: ComposeUiTest.() -> Unit) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val accounts = AccountsPages(ledger, { LocalDate(2026, 12, 20) }, { NOW.onTestDevice() })
                // The database in memory has one connection, so the reads take turns.
                val screens = SearchScreens(SearchPages(database, accounts, Dispatchers.Unconfined))
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), Place.ACCOUNTS) }
                    test()
                }
            }
        }
    }

    @Test
    fun `search is reached from the places and lists what was found`() =
        app {
            press("Search")
            waitForText("Old names, numbers and amounts are found too")

            type("kettle")

            waitForText("Payments")
            waitForText("Kettle")
        }

    @Test
    fun `a payment found leads to its page and to the list around it`() =
        app {
            press("Search")
            type("kettle")
            press("Kettle")

            waitForText("Show it among all payments")
        }

    @Test
    fun `words that nothing has say so`() =
        app {
            press("Search")
            type("zzzzzz")

            waitForText("Nothing was found")
        }
}
