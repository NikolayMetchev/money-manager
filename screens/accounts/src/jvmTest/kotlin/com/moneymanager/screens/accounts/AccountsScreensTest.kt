package com.moneymanager.screens.accounts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.accounts.Payment
import com.moneymanager.pages.accounts.PaymentFilter
import com.moneymanager.pages.accounts.PaymentWindow
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens
import com.moneymanager.screens.parts.LocalWriteLock
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.why.EntityEvidence
import com.moneymanager.screens.why.WhyScreens
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

/** A list that leads to one page, as a transaction leads to its accounts. */
private class LeadsTo(
    private val ref: PageRef,
) : Screens {
    override fun list(place: Place): PaneContent? =
        if (place == Place.OVERVIEW) ({ PageColumn { TextAction(PageAction("Open it") { open(ref) }) } }) else null
}

class AccountsScreensTest {
    private fun app(
        lock: String? = null,
        test: ComposeUiTest.() -> Unit,
    ) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                var later = 0L
                val stamp = { Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice() }
                val pages = AccountsPages(database, { LocalDate(2026, 12, 20) }, stamp)
                val evidence = EntityEvidence(WhyPages(ledger, stamp))
                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(LocalWriteLock provides lock) {
                            val why = WhyScreens(WhyPages(ledger, stamp))
                            AppFrame(listOf(AccountsScreens(pages, evidence), why), Place.ACCOUNTS)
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

    @Test
    fun `an account opened at a payment has it in sight and marked`() =
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val pages = AccountsPages(database, { LocalDate(2026, 12, 20) }) { NOW.onTestDevice() }
                val accounts = pages.list(emptySet())
                val [account, payments] =
                    accounts.groups
                        .flatMap { it.accounts }
                        .mapNotNull { it.ref as? AccountRef }
                        .map { it.account to pages.payments(it.account, PaymentFilter(), PaymentWindow()) }
                        .maxBy { it.second.lines.size }
                // Far enough down that it isn't in sight unless the list goes to it.
                val old = payments.lines.filterIsInstance<Payment>().let { it[it.size * 2 / 3] }
                val evidence = EntityEvidence(WhyPages(ledger) { NOW.onTestDevice() })
                val leads = LeadsTo(AccountRef(account, at = old.transaction))
                runComposeUiTest {
                    setContent { AppFrame(listOf(leads, AccountsScreens(pages, evidence))) }
                    onNodeWithText("Open it").performClick()

                    val marked = isSelected() and hasText(old.day) and hasText(old.after)
                    waitUntil(timeoutMillis = 30_000) { onAllNodes(marked).fetchSemanticsNodes().isNotEmpty() }
                    onAllNodes(marked).onFirst().assertIsDisplayed()
                }
            }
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

    private fun ComposeUiTest.scrollTo(text: String) =
        waitUntil(timeoutMillis = 30_000) {
            runCatching { onAllNodes(hasScrollAction()).onLast().performScrollToNode(hasText(text, substring = true)) }.isSuccess
        }

    /**
     * Presses without a pointer, as what is pressed may be scrolled out of the little window of a test. The last that
     * matches is in the page, as the places at the side come first.
     */
    private fun ComposeUiTest.press(matcher: SemanticsMatcher) {
        waitUntil(timeoutMillis = 30_000) { onAllNodes(matcher and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(matcher and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun ComposeUiTest.openAboutTesco() {
        find("Tesco")
        onAllNodes(hasText("Tesco", substring = true) and hasClickAction() and hasSetTextAction().not()).onFirst().performClick()
        waitForText("Merge")
        onNodeWithText("About").performClick()
    }

    @Test
    fun `a name on the about opens the files that say it and a file leads to its row`() =
        app {
            openAboutTesco()
            scrollTo("According to")
            press(hasText("According to", substring = true))
            press(hasText("santander.qif", substring = true) and hasText("According", substring = true).not())
            waitForText("Marked: was used for this")
        }

    @Test
    fun `the about of an account has its history`() =
        app {
            openMonzoAbout()
            scrollTo("History")
            press(hasText("History"))
            scrollTo("was added")
        }
}
