package com.moneymanager.screens.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.snapshots.SnapshotMutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.localsettings.JsonLocalSettings
import com.moneymanager.localsettings.SettingsText
import com.moneymanager.pages.sources.FolderSources
import com.moneymanager.pages.wizard.NamedPlaces
import com.moneymanager.screens.database.DatabaseOutside
import com.moneymanager.screens.parts.LocalSystemBack
import com.moneymanager.test.core.db.testLedgers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.Serializable
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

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

/** Every page of the app, at the width of a phone, with sample data. */
class PhoneWidthTest {
    private var back: () -> Unit = {}

    private fun ComposeUiTest.waitFor(matcher: SemanticsMatcher) =
        runCatching { waitUntil(timeoutMillis = 20_000) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() } }
            .getOrElse { cause ->
                val shown =
                    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
                        .fetchSemanticsNodes()
                        .flatMap { it.config[SemanticsProperties.Text] }
                throw AssertionError("${matcher.description} is not shown, only $shown", cause)
            }

    private fun ComposeUiTest.see(text: String) = waitFor(hasText(text, substring = true))

    /** Chooses the [last] or else the first thing that says [text], such as the one in the bar at the bottom. */
    private fun ComposeUiTest.choose(
        text: String,
        last: Boolean = false,
    ) {
        val matcher = hasText(text, substring = true) and hasClickAction()
        // A list draws only what is in sight, so it is turned to what is further down.
        waitUntil(timeoutMillis = 20_000) {
            onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() ||
                onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().indices.any { list ->
                    runCatching { onAllNodes(hasScrollToNodeAction())[list].performScrollToNode(matcher) }.isSuccess
                }
        }
        val nodes = onAllNodes(matcher)
        nodes[if (last) nodes.fetchSemanticsNodes().lastIndex else 0].performClick()
        waitForIdle()
        looksRight(text)
    }

    /** Nothing reaches past the sides of the screen, and no words are squeezed into a column of letters. */
    private fun ComposeUiTest.looksRight(after: String) {
        waitForIdle()
        val width = onRoot().fetchSemanticsNode().size.width
        val words = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

        fun said(node: SemanticsNode) =
            node.config
                .getOrNull(SemanticsProperties.Text)
                ?.joinToString(" ") { it.text }
                .orEmpty()

        onAllNodes(words).fetchSemanticsNodes().forEach { node ->
            val said = said(node)
            val bounds = node.boundsInRoot
            if (bounds.isEmpty) return@forEach
            assertTrue(bounds.right <= width + 1, "After $after, \"$said\" reaches past the side")
            assertTrue(
                said.length < 6 || node.size.height < node.size.width * 2,
                "After $after, \"$said\" is squeezed to ${node.size.width} by ${node.size.height}",
            )
        }
    }

    private fun ComposeUiTest.goBack() {
        runOnIdle { back() }
        waitForIdle()
    }

    private fun ComposeUiTest.place(name: String) = choose(name, last = true)

    private fun ComposeUiTest.more(name: String) {
        choose("More", last = true)
        choose(name)
    }

    private fun app(test: ComposeUiTest.() -> Unit) {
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
                    folderSources = { FolderSources(local = { error("No folders") }, drive = null) },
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
                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(
                            LocalSaveableStateRegistry provides kept,
                            LocalSystemBack provides { enabled, goBack -> SideEffect { if (enabled) back = goBack } },
                        ) {
                            Plain(app) {
                                Box(Modifier.requiredSize(360.dp, 760.dp)) { AppContent(app, start) }
                            }
                        }
                    }
                    see("Waiting for you")
                    looksRight("opening")
                    test()
                }
            } finally {
                scope.cancel()
                ledger.close()
                ledgers.delete()
            }
        }
    }

    @Test
    fun `the places in the bar at the bottom and what they open fit a phone`() =
        app {
            place("Accounts")
            choose("Marcus")
            see("Say whose")
            choose("About")
            goBack()
            place("Transactions")
            see("Went out")
            choose("Landlord Example")
            see("Join with another")
            goBack()
            choose("Add")
            see("Add a payment")
            goBack()
            place("Pay")
            see("To check")
            choose("The year")
            see("Taxable pay")
            goBack()
            place("To do")
            choose("Whose card")
            see("What each source says")
        }

    @Test
    fun `the places behind More and what they open fit a phone`() =
        app {
            more("Search")
            goBack()
            more("Spending")
            see("Went out")
            choose("Say what these")
            see("Most often")
            more("Sources")
            choose("marcus.csv")
            see("Every row")
            more("Checks")
            choose("Koinly")
            goBack()
            more("History")
            choose("You changed 8")
            see("It is in force")
        }

    @Test
    fun `the pages of Set-up fit a phone`() =
        app {
            more("Set-up")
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
            choose("Monzo CSV")
            see("Files it read")
            choose("Edit")
            see("Rules")
            see("Transaction ID")
            looksRight("the editor")
        }
}
