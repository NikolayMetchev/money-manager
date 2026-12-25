package com.moneymanager.screens.strategy

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.pages.frame.AddStrategyRef
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.strategy.EditorPages
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens
import com.moneymanager.test.core.db.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

class AddStrategyScreensTest {
    @Test
    fun `a strategy for an API is started from the page that asks for a sample`() {
        runBlocking {
            withTestLedger { ledger ->
                val editor = StrategyScreens(EditorPages(ledger, TEST_STAMP), CoroutineScope(Dispatchers.Unconfined))
                val screens =
                    object : Screens {
                        override fun list(place: Place): PaneContent? = editor.page(AddStrategyRef)

                        override fun page(ref: PageRef) = editor.page(ref)
                    }
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), Place.SET_UP) }
                    waitForText("Choose a file to try it on")
                    onAllNodes(hasText("Make one for an API") and hasClickAction()).onFirst().performClick()
                    waitForText("Say the server's address")
                    waitForText("Requests")
                }
            }
        }
    }
}
