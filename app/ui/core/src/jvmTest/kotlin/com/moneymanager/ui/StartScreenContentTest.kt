@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.wizard.NamedPlaces
import com.moneymanager.session.REVIEW_RULES
import com.moneymanager.session.RulesReview
import com.moneymanager.test.database.testLedgers
import com.moneymanager.test.di.seedRulesReview
import com.moneymanager.test.di.testAppParams
import com.moneymanager.ui.screens.database.DatabaseOutside
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock

private const val SLOW = 20_000L

/** What the app shows before there is a database. */
class StartScreenContentTest {
    @Test
    fun `a matching rules report opens in To do and blocks navigation until accepted`() {
        val ledgers = testLedgers()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val app =
            App(Platform(currency = "GBP", files = { DatabaseOutside() })) { beforeReplacing ->
                testAppParams(scope, ledgers.store, beforeReplacing = beforeReplacing)
            }
        try {
            val start =
                runBlocking {
                    ledgers.store.open(ledgers.location).use { it.database.seedRulesReview() }
                    app.open(ledgers.location).also {
                        app.databases.finishRulesCheck(checkNotNull(app.databases.current.value))
                    }
                }
            val review = assertNotNull(app.databases.rulesReview.value)
            var readyCalls = 0
            var reviewAtHandoff: RulesReview? = null
            var statusAtHandoff = emptyList<String>()
            val startupStatuses = mutableListOf<String>()
            runComposeUiTest {
                fun see(text: String) = waitUntil(timeoutMillis = SLOW) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

                setContent {
                    AppContent(
                        app,
                        start,
                        onReady = {
                            readyCalls++
                            reviewAtHandoff = app.databases.rulesReview.value
                            statusAtHandoff = startupStatuses.toList()
                        },
                        onStartupStatus = { startupStatuses.add(it) },
                    )
                }
                see("Money Manager has improved")
                runOnIdle {
                    assertEquals(1, readyCalls)
                    assertEquals(review, reviewAtHandoff)
                    assertEquals(
                        listOf("Preparing the database session…", "Displaying the first screen…"),
                        statusAtHandoff,
                    )
                }
                onNodeWithText("To do").assertIsSelected()
                onNodeWithText("Accounts").assertIsNotEnabled()
                onNodeWithText("Search").assertIsNotEnabled()
                onNodeWithText(REVIEW_RULES).assertDoesNotExist()
                onNodeWithText("Not now").assertDoesNotExist()
                onNodeWithText("Review the updated matching rules").assertDoesNotExist()
                onNodeWithText("Accept").performClick()
                waitUntil(timeoutMillis = SLOW) { app.databases.rulesReview.value == null }
                onNodeWithText("Money Manager has improved").assertDoesNotExist()
                onNodeWithText("Search").assertIsEnabled()
                runOnIdle { assertEquals(1, readyCalls) }
                assertNull(
                    app.databases.current.value
                        ?.writeLock,
                )
            }
        } finally {
            scope.cancel()
            runBlocking {
                app.databases.close()
                ledgers.delete()
            }
        }
    }

    private fun ComposeUiTest.seeStartScreen() =
        waitUntil(timeoutMillis = SLOW) { onAllNodesWithText("Start a new database").fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `without a database the start screen opens the dialogs of the front end`() {
        val ledgers = testLedgers()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val asked = mutableListOf<String>()
        var readyCalls = 0
        val platform =
            Platform(
                currency = "GBP",
                files = {
                    DatabaseOutside(
                        chooseFile = {
                            asked += "open"
                            null
                        },
                        chooseNew = {
                            asked += "new"
                            null
                        },
                    )
                },
            )
        val app =
            App(platform) { beforeReplacing ->
                testAppParams(
                    scope,
                    ledgers.store,
                    places = NamedPlaces(ledgers.store),
                    deviceName = "Test computer",
                    clock = Clock.System,
                    beforeReplacing = beforeReplacing,
                )
            }
        try {
            val start = runBlocking { app.open() }
            runComposeUiTest {
                setContent { Plain(app) { AppContent(app, start, onReady = { readyCalls++ }) } }
                seeStartScreen()
                runOnIdle { assertEquals(1, readyCalls) }
                onNodeWithText("Somewhere else…").performClick()
                waitUntil(timeoutMillis = SLOW) { "new" in asked }
                waitForIdle()
                onNodeWithText("Open a file…").performClick()
                waitUntil(timeoutMillis = SLOW) { "open" in asked }
                waitForIdle()
            }
            assertEquals(listOf("new", "open"), asked)
        } finally {
            scope.cancel()
            runBlocking { ledgers.delete() }
        }
    }
}
