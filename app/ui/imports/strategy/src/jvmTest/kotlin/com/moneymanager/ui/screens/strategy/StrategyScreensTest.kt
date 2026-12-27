package com.moneymanager.ui.screens.strategy

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.StrategyRef
import com.moneymanager.presenter.strategy.EditorPages
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.open(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

class StrategyScreensTest {
    private fun app(
        name: String,
        test: ComposeUiTest.() -> Unit,
    ) {
        runBlocking {
            withTestLedger { ledger ->
                val editor = StrategyScreens(EditorPages(ledger, TEST_STAMP), CoroutineScope(Dispatchers.Unconfined))
                // The editor is a page, so it stands in for a list here.
                val screens =
                    object : Screens {
                        override fun list(place: Place): PaneContent? = editor.page(StrategyRef(name))

                        override fun page(ref: PageRef) = editor.page(ref)
                    }
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), Place.SET_UP) }
                    test()
                }
            }
        }
    }

    @Test
    fun `a built in strategy opens with its rules and its file as text`() =
        app("Monzo CSV") {
            waitForText("Came with the app")
            waitForText("Choose a file to try it on")
            waitForText("Add a rule")
            open("About")
            waitForText("Business days apart")
            open("As text")
            waitForText("The strategy's file")
        }

    @Test
    fun `a rule shows what it says until it is opened and stays open when it moves`() =
        app("Monzo CSV") {
            waitForText("Nothing moved")
            waitForText("Leave the row out, because")
            open("Nothing moved")
            waitForText("Remove rule")
            open("Move up")
            waitForText("Remove rule")
        }

    @Test
    fun `a rule with nothing in it stays open`() =
        app("Monzo CSV") {
            open("Add a rule")
            waitForText("Add to Then")
        }

    @Test
    fun `a name that no strategy has is said`() =
        app("No such bank") {
            waitForText("There is no strategy of this name")
        }
}
