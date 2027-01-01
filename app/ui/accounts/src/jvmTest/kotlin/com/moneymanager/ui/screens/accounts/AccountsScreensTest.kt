package com.moneymanager.ui.screens.accounts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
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
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.importer.applyRequest
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.Payment
import com.moneymanager.presenter.accounts.PaymentFilter
import com.moneymanager.presenter.accounts.PaymentWindow
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.presenter.transactions.newPayment
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.di.withTestGraph
import com.moneymanager.ui.components.LocalWriteLock
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import com.moneymanager.ui.screens.importdirectory.SourceScreens
import com.moneymanager.ui.screens.todo.ToDoScreens
import com.moneymanager.ui.screens.why.EntityEvidence
import com.moneymanager.ui.screens.why.WhyScreens
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
    private lateinit var opened: LedgerDatabase

    private fun app(
        lock: String? = null,
        test: ComposeUiTest.(AccountsPages) -> Unit,
    ) {
        runBlocking {
            withTestGraph(NOW) { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                opened = database
                val pages = accounts
                val evidence = EntityEvidence(why)
                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(LocalWriteLock provides lock) {
                            val why = WhyScreens(why)
                            val screens =
                                listOf(
                                    AccountsScreens(pages, evidence, runs),
                                    why,
                                    ToDoScreens(toDo, toDoSaves, runs),
                                    SourceScreens(sources, runs, vault),
                                )
                            AppFrame(screens, Place.ACCOUNTS, tasks = params.tasks, queueEdit = runs.reviews::prepareEdit)
                        }
                    }
                    waitForText("Add an account")
                    test(pages)
                }
            }
        }
    }

    private fun ComposeUiTest.find(name: String) {
        onNode(hasSetTextAction() and hasContentDescription("Find an account")).performTextInput(name)
        waitForText(name)
    }

    @Test
    fun `unidentified payments show what still needs explaining`() =
        app {
            find("Unidentified")
            press(hasText("Unidentified") and hasClickAction())
            waitForText("payments to explain")
        }

    @Test
    fun `account payments can be filtered from a selected day`() =
        app {
            find("Monzo")
            press(hasText("Monzo", substring = true) and hasSetTextAction().not())
            press(hasText("Dates"))
            press(hasText("From"))
            press(hasText(" 15,", substring = true))
            press(hasText("Apply"))
            waitForText("From ")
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
    fun `a background merge waits in To do until it is applied`() =
        app {
            find("Barclaycard")
            press(hasText("Barclaycard", substring = true) and hasSetTextAction().not())
            press(hasText("Merge"))
            press(hasText("Marcus") and hasSetTextAction().not())
            waitForText("These two become one account")
            val merge = hasText("Merge") and hasClickAction()
            val buttons = onAllNodes(merge).fetchSemanticsNodes().size
            press(hasText("Merge"))
            waitForText("Apply it in To do")
            // The page it was opened from keeps its own Merge; the one that was pressed is gone.
            onAllNodes(merge).assertCountEquals(buttons - 1)
            onNodeWithText("To do").performClick()
            waitForText("Review changes")
            press(hasText("Review changes"))
            waitForText("1 payment will change")
            onNodeWithText("Apply").performClick()
            waitForText("Changes applied")
        }

    @Test
    fun `what was held before the first file is added from its report`() =
        app { pages ->
            val marcus = assertNotNull(runBlocking { pages.named("Marcus") })
            runBlocking {
                val gbp =
                    pages
                        .choices()
                        .assets
                        .first { it.name == "GBP" }
                        .id
                val stray =
                    PaymentForm(date = "2026-08-01", description = "Stray")
                        .from(FormAccount.Typed("Somebody"))
                        .to(FormAccount.Known(marcus, "Marcus"))
                        .amount("10")
                        .asset(gbp)
                opened.applyRequest(newPayment(stray, LocalDate(2026, 12, 20), TimeZone.UTC, NOW.onTestDevice()))
            }
            find("Marcus")
            press(hasText("Marcus") and hasSetTextAction().not())
            scrollTo("Add it")
            press(hasText("Add it"))
            waitForText("1 payment is added")
            onNodeWithText("Apply").performClick()
            waitForText("Changes applied")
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
    fun `an account owner report can be applied from To do`() =
        app { pages ->
            val account = assertNotNull(runBlocking { pages.named("Monzo") })
            openMonzoAbout()
            onNodeWithText("+ Add a name, number, owner or detail").performClick()
            waitForText("Add to Monzo")
            onNode(hasSetTextAction() and hasContentDescription("What")).performTextInput("Owner")
            press(hasText("Owner") and hasSetTextAction().not())
            onNode(hasSetTextAction() and hasContentDescription("Name of a new person")).performTextInput("Morgan")
            onNodeWithText("Prepare report").performClick()
            onNodeWithText("To do").performClick()
            waitForText("Review changes")

            fun ownsAccount(): Boolean =
                runBlocking {
                    val sections = pages.about(account)?.sections.orEmpty()
                    sections.any { section -> section.title == "Owner" && section.lines.any { it.value == "Morgan" } }
                }

            assertFalse(ownsAccount())
            press(hasText("Review changes"))
            waitForText("Add Morgan as an owner of Monzo")
            onNodeWithText("Apply").performClick()
            waitForText("Changes applied")
            waitUntil(timeoutMillis = 30_000) { ownsAccount() }
        }

    @Test
    fun `a location can be chosen from an account about tab`() =
        app { pages ->
            val account = assertNotNull(runBlocking { pages.named("Monzo") })
            openMonzoAbout()
            onNodeWithText("+ Add a name, number, owner or detail").performClick()
            waitForText("Add to Monzo")
            onNode(hasSetTextAction() and hasContentDescription("What")).performTextInput("Location")
            press(hasText("Location") and hasSetTextAction().not())
            onNode(hasSetTextAction() and hasContentDescription("Location")).performTextInput("Paris")
            press(hasText("Paris") and hasSetTextAction().not())
            onNodeWithText("Add").performClick()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Add to Monzo").fetchSemanticsNodes().isEmpty() }
            waitUntil(timeoutMillis = 30_000) {
                runBlocking {
                    val sections = pages.about(account)?.sections.orEmpty()
                    sections.any { section -> section.lines.any { it.value == "Paris" } }
                }
            }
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
            withTestGraph(NOW) { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val pages = accounts
                val accounts = pages.list(emptySet())
                val [account, payments] =
                    accounts.groups
                        .flatMap { it.accounts }
                        .mapNotNull { it.ref as? AccountRef }
                        .map { it.account to pages.payments(it.account, PaymentFilter(), PaymentWindow()) }
                        .maxBy { it.second.lines.size }
                // Far enough down that it isn't in sight unless the list goes to it.
                val old = payments.lines.filterIsInstance<Payment>().let { it[it.size * 2 / 3] }
                val evidence = EntityEvidence(why)
                val leads = LeadsTo(AccountRef(account, at = old.transaction))
                runComposeUiTest {
                    setContent { AppFrame(listOf(leads, AccountsScreens(pages, evidence, runs))) }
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
