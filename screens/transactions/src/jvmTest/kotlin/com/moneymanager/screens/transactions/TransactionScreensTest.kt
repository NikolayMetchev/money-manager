package com.moneymanager.screens.transactions

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.transactions.FormAccount
import com.moneymanager.pages.transactions.TransactionPages
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.screens.why.WhyScreens
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

class TransactionScreensTest {
    @Test
    fun `a payment is changed on its form from the list and the save can be undone`(): Unit =
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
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
                            listOf(transactions, WhyScreens(WhyPages(ledger, stamp), transactions)),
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

    @Test
    fun `a payment is joined with another from its page after seeing what that does`(): Unit =
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                val scope = CoroutineScope(Dispatchers.Unconfined)
                var later = NOW.toEpochMilliseconds()
                val stamp = { Instant.fromEpochMilliseconds(++later).onTestDevice() }
                val pages = TransactionPages(database, stamp, scope, dispatcher = Dispatchers.Unconfined)
                val today = LocalDate(2026, 12, 20)
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val asset =
                    pages
                        .choices()
                        .assets
                        .first { it.symbol == "GBP" }
                        .id
                // The same rent typed twice, three weeks apart, so that nothing takes the two for one by itself.
                for (date in listOf("2026-11-01", "2026-11-22")) {
                    val open = checkNotNull(pages.openForm(null, today))
                    val form =
                        open.form.copy(
                            date = date,
                            description = "Rent for the studio",
                            from = FormAccount.Typed("Studio savings"),
                            to = FormAccount.Typed("Studio landlord"),
                            amount = "1234",
                            asset = asset,
                        )
                    pages.save(open, form, today)
                }
                val changes = MutableStateFlow("0")
                val transactions = TransactionScreens(pages) { today }
                runComposeUiTest {
                    setContent {
                        AppFrame(
                            listOf(transactions, WhyScreens(WhyPages(ledger, stamp), transactions)),
                            opensWith = Place.TRANSACTIONS,
                            changes = changes,
                        )
                    }
                    waitForText("Studio landlord")
                    onAllNodesWithText("Studio landlord", substring = true).onFirst().performClick()
                    waitForText("Join with another")
                    onNodeWithText("Join with another").performClick()
                    waitForText("Join with another payment")
                    waitForText("21 days earlier")
                    onNodeWithText("21 days earlier", substring = true).performClick()
                    waitForText("Are these one payment?")
                    onNodeWithText("They are one").performScrollTo().performClick()
                    waitForText("These will be one payment.")
                    onAllNodesWithText("They are one").onLast().performClick()
                    waitUntil(timeoutMillis = 30_000) {
                        onAllNodesWithText("Are these one payment?").fetchSemanticsNodes().isEmpty()
                    }
                    changes.value = "1"
                    waitForText("Join with another")
                }
                assertEquals(
                    1,
                    TransactionQueries(database).page(TransactionFilter(text = "Studio"), limit = 10).rows.size,
                )
                scope.cancel()
            }
        }
}
