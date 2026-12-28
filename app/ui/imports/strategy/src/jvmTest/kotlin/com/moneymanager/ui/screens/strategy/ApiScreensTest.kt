package com.moneymanager.ui.screens.strategy

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.builtin.builtInStrategies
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
import kotlin.test.assertTrue

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

/** The rule cards that are drawn. */
private fun ComposeUiTest.ruleCards() = onAllNodes(hasContentDescription("Rule ", substring = true)).fetchSemanticsNodes().size

class ApiScreensTest {
    /** Every request of the built-in strategy shows its rules, one card each. */
    private fun showsTheRulesOfEveryRequest(name: String) {
        val strategy = builtInStrategies.single { it.name == name }
        assertTrue(strategy.requests.any { it.rules.isNotEmpty() }, name)
        runBlocking {
            withTestLedger { ledger ->
                val editor = StrategyScreens(EditorPages(ledger, TEST_STAMP), CoroutineScope(Dispatchers.Unconfined))
                val screens =
                    object : Screens {
                        override fun list(place: Place): PaneContent? = editor.page(StrategyRef(name))

                        override fun page(ref: PageRef) = editor.page(ref)
                    }
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), Place.SET_UP) }
                    waitForText("Add a request")
                    for (request in strategy.requests) {
                        click(request.name)
                        waitForText("How it is asked")
                        waitForText("${request.method} ${request.path}")
                        waitUntil(timeoutMillis = 30_000) { ruleCards() == request.rules.size }
                        if (request.rules.isNotEmpty()) {
                            onAllNodes(hasContentDescription("Rule 1")).onFirst().performScrollTo().performClick()
                            waitForText("Remove rule")
                            onAllNodes(hasContentDescription("Rule 1")).onFirst().performScrollTo().performClick()
                        }
                        // On a narrow screen the requests are a part of their own.
                        if (onAllNodesWithText("Add a request").fetchSemanticsNodes().isEmpty()) click("Requests")
                    }
                }
            }
        }
    }

    @Test
    fun `a bank strategy shows the rules of its accounts and of its transactions`() = showsTheRulesOfEveryRequest("Monzo")

    @Test
    fun `how a request is paged can be seen`() {
        runBlocking {
            withTestLedger { ledger ->
                val editor = StrategyScreens(EditorPages(ledger, TEST_STAMP), CoroutineScope(Dispatchers.Unconfined))
                val screens =
                    object : Screens {
                        override fun list(place: Place): PaneContent? = editor.page(StrategyRef("Monzo"))

                        override fun page(ref: PageRef) = editor.page(ref)
                    }
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), Place.SET_UP) }
                    click("transactions")
                    click("How it is asked")
                    waitForText("before the oldest item")
                    waitForText("Formats of its time")
                }
            }
        }
    }

    @Test
    fun `an exchange shows the rules of each of its requests`() = showsTheRulesOfEveryRequest("Kraken")
}
