package com.moneymanager.ui.screens.settings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.screens.why.EntityEvidence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

private fun ComposeUiTest.type(text: String) = onAllNodes(hasSetTextAction()).onLast().performTextInput(text)

private class Remembered : LocalSettings {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(
        key: String,
        value: String,
    ) {
        values[key] = value
    }

    override fun remove(key: String) {
        values -= key
    }
}

class SetupScreensTest {
    private val changes = MutableStateFlow("0")

    private fun app(test: ComposeUiTest.(SetupPages) -> Unit) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                var later = 0L
                val stamp = { Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice() }
                val pages = SetupPages(ledger, stamp, DeviceMemory(Remembered()), "desk")
                val evidence = EntityEvidence(WhyPages(ledger, stamp))
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val tasks = TaskManager(scope)
                runComposeUiTest {
                    setContent { AppFrame(listOf(SetupScreens(pages, evidence)), Place.SET_UP, changes = changes, tasks = tasks) }
                    waitForText("This database")
                    test(pages)
                }
                scope.cancel()
            }
        }
    }

    // The app reads pages again when the ledger says that it changed. It is said seldom, as a page that reads the
    // database while something is being saved to it can make the save fail.
    private fun ComposeUiTest.waitForSaved(shown: ComposeUiTest.() -> Boolean) {
        var looked = 0
        var said = TimeSource.Monotonic.markNow()
        waitUntil(timeoutMillis = 30_000) {
            if (said.elapsedNow() > 2.seconds) {
                said = TimeSource.Monotonic.markNow()
                changes.value = (++looked).toString()
            }
            shown()
        }
    }

    @Test
    fun `a person is added from the list and opens`() =
        app {
            click("People")
            click("Add a person")
            type("Sam Sample")
            onAllNodes(hasText("Add") and hasClickAction()).onLast().performClick()
            waitForText("No account is theirs yet")
            waitForText("No payments name them")
        }

    @Test
    fun `a category needs a name that no other has`() =
        app { pages ->
            click("Categories")
            click("Add a category")
            onAllNodes(hasText("Add") and hasClickAction()).onLast().assertIsNotEnabled()
            click("Cancel")
            click("Add a category")
            type("Unusual")
            onAllNodes(hasText("Add") and hasClickAction()).onLast().performClick()
            waitForSaved { onAllNodesWithText("Unusual").fetchSemanticsNodes().isNotEmpty() }
            click("Add a category")
            type("Unusual")
            waitForText("There is one of this name already")
        }

    @Test
    fun `a category dragged onto another goes inside it`() =
        app { pages ->
            runBlocking {
                pages.categories.add("Alpha", null)
                pages.categories.add("Beta", null)
            }
            click("Categories")
            waitForText("Beta")
            val holding = onAllNodesWithText("▾").fetchSemanticsNodes().size
            val from = onNodeWithText("Beta").fetchSemanticsNode().boundsInRoot
            val onto = onNodeWithText("Alpha").fetchSemanticsNode().boundsInRoot
            onNodeWithText("Beta").performMouseInput {
                moveTo(center)
                press()
                moveBy(Offset(0f, 30f))
                moveBy(Offset(0f, onto.center.y - from.center.y - 30f))
                release()
            }
            waitForSaved { onAllNodesWithText("▾").fetchSemanticsNodes().size > holding }
        }

    @Test
    fun `an asset shows where it is held and its names`() =
        app {
            click("Assets")
            click("BTC")
            waitForText("There are no prices yet")
            waitForText("Also known as")
        }

    @Test
    fun `a category page removes it and leaving the question keeps it`() =
        app { pages ->
            runBlocking { pages.categories.add("Unusual", null) }
            click("Categories")
            click("Unusual")
            click("Remove")
            click("Cancel")
            waitForText("Unusual")
            click("Remove")
            onAllNodes(hasSetTextAction()).onLast().performClick()
            click("No category")
            onAllNodes(hasText("Remove") and hasClickAction()).onLast().performClick()
            waitForSaved { onAllNodesWithText("Unusual").fetchSemanticsNodes().isEmpty() }
        }

    @Test
    fun `a category closes over those inside it`() =
        app { pages ->
            runBlocking {
                pages.categories.add("Outer", null)
                pages.categories.add(
                    "Inner",
                    pages.categories
                        .tree()
                        .lines
                        .single { it.name == "Outer" }
                        .id,
                )
            }
            click("Categories")
            waitForText("Inner")
            val arrows = onAllNodes(hasText("▾") and hasClickAction())
            val outer = onNodeWithText("Outer").fetchSemanticsNode().boundsInRoot
            val beside =
                arrows.fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.center.y in outer.top..outer.bottom }
            arrows[beside].performClick()
            waitUntil { onAllNodesWithText("Inner").fetchSemanticsNodes().isEmpty() }
        }

    @Test
    fun `an asset is added only with a code`() =
        app {
            click("Assets")
            click("Add")
            onAllNodes(hasText("Add") and hasClickAction()).onLast().assertIsNotEnabled()
            click("Cancel")
        }

    @Test
    fun `the strategies are listed by name`() =
        app { pages ->
            val name =
                runBlocking {
                    pages.strategies
                        .list()
                        .first()
                        .name
                }
            click("Strategies")
            click("Not used yet")
            waitForText(name)
        }

    @Test
    fun `the default location can not be removed`() =
        app {
            click("Locations")
            click("Europe/London")
            waitForText("It is the default location")
        }

    /** Opens a part that is at the foot of a page, which the little window of a test may not have composed. */
    private fun ComposeUiTest.openPart(name: String) {
        // The list of tasks scrolls too once something was saved, so the page is not always the last that does.
        waitUntil(timeoutMillis = 30_000) {
            val scrolling = onAllNodes(hasScrollAction())
            (0 until scrolling.fetchSemanticsNodes().size).any {
                runCatching { scrolling[it].performScrollToNode(hasText(name)) }.isSuccess
            }
        }
        onAllNodes(hasText(name) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun `a person page says why and has a history`() =
        app {
            click("People")
            click("Add a person")
            type("Sam Sample")
            onAllNodes(hasText("Add") and hasClickAction()).onLast().performClick()
            waitForText("No account is theirs yet")
            openPart("Why")
            openPart("Sam Sample")
            waitForText("Typed by you")
            openPart("History")
            waitForText("You added it")
        }

    @Test
    fun `an asset page says why and has a history`() =
        app {
            click("Assets")
            click("BTC")
            openPart("Why")
            openPart("History")
            waitForText("Shown as: ")
        }

    @Test
    fun `two people are merged by a task`() =
        app { pages ->
            click("People")
            click("Sam Rivers")
            mergeWith("Jo Rivers")
            waitForText("Sam Rivers gets")
            confirmMerge()
            waitForText("Merge Jo Rivers into Sam Rivers: Saved")
        }

    @Test
    fun `two assets are merged by a task`() =
        app {
            click("Assets")
            click("EUR")
            mergeWith("JPY")
            waitForText("Its amounts, names and codes move here")
            confirmMerge()
            waitForText("Merge JPY into EUR: Saved")
        }

    private fun ComposeUiTest.mergeWith(other: String) {
        openPart("Merge with…")
        waitForText("Cancel")
        onAllNodes(hasSetTextAction()).onLast().performClick()
        waitForText("Type to search")
        // The option in the list that opened: the page behind has a row of the same name.
        onAllNodes(hasText(other, substring = true) and hasClickAction()).onLast().performClick()
        click("Merge…")
    }

    private fun ComposeUiTest.confirmMerge() = onAllNodes(hasText("Merge") and hasClickAction()).onLast().performClick()
}
