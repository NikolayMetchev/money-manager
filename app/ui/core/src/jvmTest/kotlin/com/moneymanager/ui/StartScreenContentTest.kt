@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.wizard.NamedPlaces
import com.moneymanager.test.database.testLedgers
import com.moneymanager.test.di.testAppParams
import com.moneymanager.ui.screens.database.DatabaseOutside
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

private const val SLOW = 20_000L

/** What the app shows before there is a database. */
class StartScreenContentTest {
    private fun ComposeUiTest.seeStartScreen() =
        waitUntil(timeoutMillis = SLOW) { onAllNodesWithText("Start a new database").fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `without a database the start screen opens the dialogs of the front end`() {
        val ledgers = testLedgers()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val asked = mutableListOf<String>()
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
                setContent { Plain(app) { AppContent(app, start) } }
                seeStartScreen()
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
