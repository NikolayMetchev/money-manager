package com.moneymanager.screens.accounts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.frame.Place
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.screens.parts.LocalWriteLock
import com.moneymanager.test.core.db.onTestDevice
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

class AccountsScreensTest {
    private fun app(
        lock: String? = null,
        test: ComposeUiTest.() -> Unit,
    ) {
        runBlocking {
            withInMemoryLedger { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                var later = 0L
                val pages =
                    AccountsPages(database, { LocalDate(2026, 12, 20) }) {
                        Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                    }
                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(LocalWriteLock provides lock) {
                            AppFrame(listOf(AccountsScreens(pages)), Place.ACCOUNTS)
                        }
                    }
                    waitForText("Add an account")
                    test()
                }
            }
        }
    }

    private fun ComposeUiTest.find(name: String) {
        onNode(hasSetTextAction() and hasContentDescription("Find an account")).performTextInput(name)
        waitForText(name)
    }

    @Test
    fun `a locked database can be read and nothing in it changed`() =
        app(lock = "A newer copy is in the cloud") {
            onNodeWithText("Add an account").assertIsNotEnabled()
            find("Monzo")
            onAllNodes(hasText("Monzo", substring = true) and hasClickAction() and hasSetTextAction().not()).onFirst().performClick()
            waitForText("Merge")
            onNodeWithText("Rename").assertIsNotEnabled()
            onNodeWithText("Merge").assertIsNotEnabled()
            onNodeWithText("About").assertIsEnabled()
        }

    @Test
    fun `an account is found and opened on its payments and its about`() =
        app {
            find("Monzo")
            onAllNodes(hasText("Monzo", substring = true) and hasClickAction() and hasSetTextAction().not()).onFirst().performClick()
            waitForText("Merge")
            onNodeWithText("About").performClick()
            // What the tab says is read off the main thread, so there may be nothing to scroll to yet.
            waitUntil(timeoutMillis = 30_000) {
                runCatching {
                    onAllNodes(hasScrollAction())
                        .onLast()
                        .performScrollToNode(hasText("+ Add a name, number, owner or detail"))
                }.isSuccess
            }
            onNodeWithText("+ Add a name, number, owner or detail").performClick()
            waitForText("Add to Monzo")
            onNodeWithText("Cancel").performClick()
        }

    @Test
    fun `an added account opens its page and can be found`() =
        app {
            onNodeWithText("Add an account").performClick()
            waitForText("Whose is it?")
            onNode(hasSetTextAction() and hasContentDescription("Name")).performTextInput("Holiday pot")
            onNodeWithText("Add").performClick()
            waitForText("Rename")
            waitForText("Delete")
        }

    @Test
    fun `the form for an account needs a name and can be left`() =
        app {
            onNodeWithText("Add an account").performClick()
            waitForText("Whose is it?")
            onNodeWithText("Add").assertIsNotEnabled()
            onNodeWithText("Cancel").performClick()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Whose is it?").fetchSemanticsNodes().isEmpty() }
        }

    @Test
    fun `a name that no account has says so`() =
        app {
            onNode(hasSetTextAction() and hasContentDescription("Find an account")).performTextInput("nothing like it")
            waitForText("No account is called that")
        }

    private fun ComposeUiTest.openMonzoAbout() {
        find("Monzo")
        onAllNodes(hasText("Monzo", substring = true) and hasClickAction() and hasSetTextAction().not()).onFirst().performClick()
        waitForText("Merge")
        onNodeWithText("About").performClick()
        waitUntil(timeoutMillis = 30_000) {
            runCatching {
                onAllNodes(hasScrollAction())
                    .onLast()
                    .performScrollToNode(hasText("+ Add a name, number, owner or detail"))
            }.isSuccess
        }
    }

    @Test
    fun `a name is offered to be moved to another account`() =
        app {
            openMonzoAbout()
            waitUntil(timeoutMillis = 30_000) {
                runCatching { onAllNodes(hasScrollAction()).onLast().performScrollToNode(hasText("Move")) }.isSuccess
            }
            onAllNodesWithText("Move").onFirst().performClick()
            waitForText("Always, when it says Monzo current account")
        }
}
