package com.moneymanager.screens.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.snapshots.SnapshotMutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.localsettings.JsonLocalSettings
import com.moneymanager.localsettings.SettingsText
import com.moneymanager.pages.sources.FolderSources
import com.moneymanager.pages.wizard.NamedPlaces
import com.moneymanager.screens.database.DatabaseOutside
import com.moneymanager.screens.parts.LocalFingers
import com.moneymanager.screens.parts.LocalSystemBack
import com.moneymanager.test.core.db.testLedgers
import com.moneymanager.test.screens.usable.misfits
import com.moneymanager.test.screens.usable.notReachedByTab
import com.moneymanager.test.screens.usable.unusable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private val PHONE = DpSize(360.dp, 760.dp)

private val WINDOW = DpSize(1024.dp, 760.dp)

/** A phone held sideways and a tablet held upright, both wide enough to be laid out as a window. */
private val SIDEWAYS = DpSize(890.dp, 400.dp)

private val TABLET = DpSize(800.dp, 1280.dp)

/** Narrower than this and the places are in a bar at the bottom. */
private val SMALL = 600.dp

private const val LARGEST_TYPE = 2f

private const val SCREEN = "screen"

private class MemoryText : SettingsText {
    private var text: String? = null

    override fun read(): String? = text

    override fun write(text: String) {
        this.text = text
    }
}

/**
 * What a phone can keep of a page while it is away, which is less than a computer can: a list's keys and what a page
 * remembers have to be plain values, or the app ends there.
 */
private fun aPhoneCanKeep(value: Any): Boolean =
    when (value) {
        is SnapshotMutableState<*> -> value.value?.let(::aPhoneCanKeep) ?: true

        is String, is Number, is Boolean, is Char, is Enum<*>, is Serializable -> true

        // The key that a list makes up itself, which on Android is one that can be kept.
        else -> value::class.simpleName == "DefaultLazyKey"
    }

private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

/**
 * Every page of the app with sample data, on a [size] of screen with letters [fontScale] times as large. Each page it
 * comes to has to fit, name every control and give each to the keyboard. [fingers] is whether a finger touches it.
 */
abstract class EveryPageTest(
    private val size: DpSize,
    private val fontScale: Float,
    private val fingers: Boolean = false,
) {
    private var back: () -> Unit = {}
    private val wrong = linkedSetOf<String>()

    private fun ComposeUiTest.waitFor(matcher: SemanticsMatcher) =
        runCatching { waitUntil(timeoutMillis = 20_000) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() } }
            .getOrElse { cause ->
                val shown =
                    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
                        .fetchSemanticsNodes()
                        .flatMap { it.config[SemanticsProperties.Text] }
                throw AssertionError("${matcher.description} is not shown, only $shown", cause)
            }

    internal fun ComposeUiTest.see(text: String) = waitFor(hasText(text, substring = true))

    /** Chooses the first thing that says [text] and is [also] so, and looks at what that shows. */
    internal fun ComposeUiTest.choose(
        text: String,
        shows: String? = null,
        also: SemanticsMatcher = hasClickAction(),
    ) {
        val matcher = hasText(text, substring = true) and also
        // A list draws only what is in sight, so it is turned to what is further down.
        waitUntil(timeoutMillis = 20_000) {
            onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() ||
                onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().indices.any { list ->
                    runCatching { onAllNodes(hasScrollToNodeAction())[list].performScrollToNode(matcher) }.isSuccess
                }
        }
        // Where it is in a page that scrolls, it is brought into sight first. It fails for what is in no such page.
        if (onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            onAllNodes(matcher)[0].performScrollTo()
        }
        onAllNodes(matcher)[0].performClick()
        waitForIdle()
        shows?.let { see(it) }
        look(text)
    }

    private fun ComposeUiTest.toTheTop() {
        val lists = onAllNodes(hasScrollToIndexAction())
        repeat(lists.fetchSemanticsNodes().size) { lists[it].performScrollToIndex(0) }
        waitForIdle()
    }

    internal fun ComposeUiTest.look(after: String) {
        // A page that is still being read or worked out shows a bar that moves, and not yet what is to be looked at.
        val moving = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        waitUntil(timeoutMillis = 20_000) { onAllNodes(moving).fetchSemanticsNodes().isEmpty() }
        val found = misfits(hasTestTag(SCREEN), largeType = fontScale > 1f) + unusable()
        toTheTop()
        (found + notReachedByTab()).forEach { wrong += "After $after: $it" }
        // Walking with Tab scrolls the lists, which what comes next doesn't expect.
        toTheTop()
    }

    internal fun ComposeUiTest.goBack() {
        runOnIdle { back() }
        waitForIdle()
    }

    internal fun ComposeUiTest.place(name: String) = choose(name, also = hasRole(Role.Tab))

    /** A place that a small screen has behind "More". */
    internal fun ComposeUiTest.more(name: String) {
        if (size.width < SMALL) place("More")
        if (name == "Search") choose(name) else place(name)
    }

    @OptIn(ExperimentalTestApi::class)
    internal fun app(test: ComposeUiTest.() -> Unit) {
        runBlocking {
            val ledgers = testLedgers()
            val store = ledgers.store
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val vault = inMemoryCredentialVault()
            val platform =
                Platform(
                    deviceName = "Test phone",
                    currency = "GBP",
                    places = NamedPlaces(store),
                    folderSources = { FolderSources(local = { error("No folders") }) },
                    files = { DatabaseOutside(chooseFile = { null }, showsPaths = false) },
                )
            val app =
                App(
                    platform,
                    JsonLocalSettings(MemoryText()),
                    store,
                    vault,
                    driveProviders({ error("No Drive") }, offered = false),
                    account = null,
                    scope,
                )
            val ledger =
                app.databases.create(ledgers.location) { made ->
                    generateSampleData(made.database, SampleSize(0), seed = 1, now = NOW)
                }
            try {
                val start = app.open()
                val kept = SaveableStateRegistry(restoredValues = null, canBeSaved = ::aPhoneCanKeep)
                // The window is the screen, so that what opens over a page is as narrow too.
                runDesktopComposeUiTest(size.width.value.toInt(), size.height.value.toInt()) {
                    setContent {
                        CompositionLocalProvider(
                            LocalSaveableStateRegistry provides kept,
                            LocalSystemBack provides { enabled, goBack -> SideEffect { if (enabled) back = goBack } },
                            LocalDensity provides Density(1f, fontScale),
                            LocalFingers provides fingers,
                        ) {
                            Plain(app) {
                                Box(Modifier.requiredSize(size).testTag(SCREEN)) { AppContent(app, start) }
                            }
                        }
                    }
                    see("Waiting for you")
                    look("opening")
                    test()
                }
            } finally {
                scope.cancel()
                ledger.close()
                ledgers.delete()
            }
        }
        assertTrue(wrong.isEmpty(), "${wrong.size} things are wrong:\n" + wrong.joinToString("\n"))
    }

    @Test
    fun `accounts and transactions and pay and to do`() =
        app {
            place("Accounts")
            choose("Marcus", shows = "Say whose")
            // A dialog over the page.
            choose("Say whose", shows = "Whose is it?")
            choose("Cancel")
            choose("Say what it is worth", shows = "What is it worth?")
            choose("Cancel")
            choose("About")
            goBack()
            place("Transactions")
            see("Went out")
            choose("Landlord Example", shows = "Join with another")
            goBack()
            choose("Add", shows = "Add a payment")
            goBack()
            more("Overview")
            place("Pay")
            see("To check")
            choose("The year", shows = "Taxable pay")
            goBack()
            place("To do")
            choose("Whose card", shows = "What each source says")
        }

    @Test
    fun `search and spending and sources and checks and history`() =
        app {
            more("Search")
            goBack()
            more("Spending")
            see("Went out")
            choose("Say what these", shows = "Most often")
            more("Sources")
            choose("marcus.csv", shows = "Every row")
            goBack()
            choose("What is covered")
            goBack()
            more("Checks")
            choose("Koinly")
            goBack()
            more("History")
            choose("You changed 8", shows = "It is in force")
        }

    @Test
    fun `the pages of Set-up`() =
        app {
            more("Set-up")
            listOf(
                "People" to "Alex Morgan",
                "Assets" to "Bitcoin",
                "Categories" to "Groceries",
                "Locations" to "London",
            ).forEach { [page, one] ->
                choose(page)
                choose(one)
                goBack()
                goBack()
                see("This database")
            }
            choose("Categories")
            choose("Add a category", shows = "Name")
            choose("Cancel")
            goBack()
            listOf(
                "People",
                "Assets",
                "Categories",
                "Connections",
                "Folders",
                "Locations",
                "Defaults",
                "The database",
                "Databases",
                "Credentials",
                "The app",
            ).forEach { page ->
                choose(page)
                goBack()
                see("This database")
            }
            choose("Strategies")
            choose("Add a strategy")
            goBack()
            choose("Monzo CSV", shows = "Files it read")
            // The editor reads the sample after it is shown, and says what came of it when it has.
            choose("Edit", shows = "is read.")
            see("Transaction ID")
        }
}

class PhoneEveryPageTest : EveryPageTest(PHONE, fontScale = 1f) {
    private fun ComposeUiTest.fontScaleOf(text: String): Float {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = onAllNodes(hasText(text), useUnmergedTree = true)[0].fetchSemanticsNode()
        assertEquals(true, node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts))
        return layouts
            .single()
            .layoutInput.density.fontScale
    }

    /** A computer's Java has no size of text of its own, so the app keeps one. */
    @Test
    fun `the chosen size of text is used by the pages and what opens over them`() =
        app {
            more("Set-up")
            choose("The app", shows = "Text size: Normal")
            onNode(hasText("Text size: Normal") and hasClickAction()).performClick()
            onNode(hasText("Largest") and hasClickAction()).performClick()
            waitForIdle()
            assertEquals(LARGEST_TYPE, fontScaleOf("Text size: Largest"))
            onNode(hasText("Text size: Largest") and hasClickAction()).performClick()
            waitForIdle()
            assertEquals(LARGEST_TYPE, fontScaleOf("Normal"))
        }
}

class PhoneLargeTypeEveryPageTest : EveryPageTest(PHONE, LARGEST_TYPE)

class WindowEveryPageTest : EveryPageTest(WINDOW, fontScale = 1f)

class WindowLargeTypeEveryPageTest : EveryPageTest(WINDOW, LARGEST_TYPE)

class SidewaysEveryPageTest : EveryPageTest(SIDEWAYS, fontScale = 1f, fingers = true)

class TabletEveryPageTest : EveryPageTest(TABLET, fontScale = 1f, fingers = true)
