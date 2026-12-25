package com.moneymanager.screens.why

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.why.TransactionWhy
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens
import com.moneymanager.screens.parts.LocalWriteLock
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

/** A list that leads to one transaction. */
private class OneTransaction(
    private val id: Long,
) : Screens {
    override fun list(place: Place): PaneContent = { PageColumn { TextAction(PageAction("Open it") { open(TransactionRef(id)) }) } }
}

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

class WhyScreensTest {
    @Test
    fun `an amount opens its reasons and they lead to the row of the file`(): Unit =
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val pages = WhyPages(ledger) { NOW.onTestDevice() }
                // A transaction with an amount that a row of a file says.
                val found: Pair<TransactionWhy, String> =
                    (1L..200L).firstNotNullOf { id ->
                        val why = pages.transaction(id) ?: return@firstNotNullOf null
                        val amount = why.amounts.first()
                        val record =
                            amount.fact.supports
                                .firstOrNull()
                                ?.records
                                ?.singleOrNull() ?: return@firstNotNullOf null
                        val line = record.line ?: return@firstNotNullOf null
                        val place = assertNotNull(pages.place(amount.leg, line))
                        if (place.rows.isEmpty()) null else why to record.source
                    }
                val [why, source] = found
                runComposeUiTest {
                    setContent { AppFrame(listOf(OneTransaction(why.id), WhyScreens(pages))) }
                    onNodeWithText("Open it").performClick()
                    waitForText(why.common)

                    onAllNodesWithText(why.amounts.first().account).onFirst().performClick()
                    waitForText("Used")
                    onNode(hasText(source, substring = true) and hasText("●", substring = true)).performClick()

                    waitForText("Row ")
                    onNodeWithText("What it became").assertExists()
                    onNodeWithText("Rows around it").assertExists()
                }
                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(LocalWriteLock provides "another program is writing") {
                            AppFrame(listOf(OneTransaction(why.id), WhyScreens(pages)))
                        }
                    }
                    onNodeWithText("Open it").performClick()
                    waitForText("Nothing can be changed: another program is writing")
                }
            }
        }
}
