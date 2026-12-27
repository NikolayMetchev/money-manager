package com.moneymanager.ui.screens.spending

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.importengineapi.CategoryChoice
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.spending.Assignment
import com.moneymanager.presenter.spending.GroupOrder
import com.moneymanager.presenter.spending.SpendingPages
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.screens.transactions.TransactionScreens
import com.moneymanager.ui.screens.why.WhyScreens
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

    private fun app(
        width: Dp = 1024.dp,
        opensWith: Place = Place.SPENDING,
        before: suspend (SpendingPages) -> Unit = {},
        test: ComposeUiTest.() -> Unit,
    ) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(200), seed = 1, now = NOW)
                var later = 0L
                val scope = CoroutineScope(Dispatchers.Unconfined)
                val stamp = { Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice() }
                val pages =
                    SpendingPages(database, { LocalDate(2026, 12, 20) }, stamp, SaveQueues(scope), dispatcher = Dispatchers.Unconfined)
                val transactions = TransactionPages(ledger, stamp, SaveQueues(scope), dispatcher = Dispatchers.Unconfined)
                before(pages)
                val screens =
                    TransactionScreens(transactions) { LocalDate(2026, 12, 20) }.let {
                        listOf(SpendingScreens(pages, transactions), it, WhyScreens(WhyPages(ledger, stamp), it))
                    }
                runComposeUiTest {
                    setContent {
                        Box(Modifier.requiredSize(width, 768.dp)) {
                            AppFrame(screens, opensWith, changes = changes)
                        }
                    }
                    waitForText(if (opensWith == Place.SPENDING) "Went out" else "transactions")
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
    fun `a group opens as a page of its own on a small screen`() =
        app(width = 400.dp) {
            click("No category")
            click("All time")
            waitForText("Accept all suggestions")
            click(" payments")
            // The page takes the place of the list.
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Accept all suggestions").fetchSemanticsNodes().isEmpty() }
            waitUntil(timeoutMillis = 30_000) {
                onAllNodesWithContentDescription("Open ", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }

    @Test
    fun `the category on the page of a payment leads to the page of the category`() =
        app(
            opensWith = Place.TRANSACTIONS,
            before = { pages ->
                val groups = pages.uncategorised(null, emptySet()).model(wentOut = true, GroupOrder.MOST).groups
                val garden = groups.single { it.name == "Garden Centre" }
                pages.give(garden.name, listOf(Assignment(garden.payments.map { it.record }, CategoryChoice.Named("Errands"))))
            },
        ) {
            click("Garden Centre")
            click("Category: Errands")
            waitForText("Who was paid")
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
