package com.moneymanager.ui.screens.wizard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.credentialvault.StoredApiCredential
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.ImportSubfolder
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.setup.CataloguePages
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.presenter.wizard.WizardPages
import com.moneymanager.query.StatusQueries
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.session.Databases
import com.moneymanager.strategycatalog.Catalogue
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
import com.moneymanager.ui.components.MoneyTheme
import com.moneymanager.ui.test.misfits
import com.moneymanager.ui.test.notReachedByTab
import com.moneymanager.ui.test.unusable
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

private const val SLOW = 30_000L
private const val SCREEN = "screen"

private class MapSettings : LocalSettings {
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

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = SLOW) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

/** Everything that is wrong with what is shown, for a keyboard, a screen reader or large type. */
private fun ComposeUiTest.wrong(): List<String> = misfits(hasTestTag(SCREEN), largeType = true) + unusable() + notReachedByTab()

private fun ComposeUiTest.onAPhoneInLargeType(content: @Composable () -> Unit) =
    setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
            MoneyTheme { Box(Modifier.fillMaxSize().testTag(SCREEN)) { content() } }
        }
    }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text) and hasClickAction()).onFirst().performClick()
}

/** A computer that has no database yet, and no network. */
private class Computer(
    val ledgers: TestLedgers = testLedgers(),
) {
    val settings = MapSettings()
    val clouds = CloudDatabases(ledgers.store, settings, InMemoryCloud(), { "a computer" })
    val databases = Databases(ledgers.store, settings, clouds)
    val vault = inMemoryCredentialVault()

    val ledger get() = checkNotNull(databases.current.value)

    val start =
        StartPages(
            databases,
            clouds,
            object : Places {
                override val version1 = "/home/jo/money_manager.db"

                override suspend fun newLocation() = ledgers.location

                override suspend fun locationFor(name: String) = ledgers.location
            },
            account = null,
        )

    fun wizard(
        folders: FolderSources? = null,
        connections: Boolean = false,
    ): Pair<WizardPages, WizardContent> {
        val database = ledger.database
        val memory = DeviceMemory(settings)
        val setup = SetupPages(ledger, { Clock.System.now().onTestDevice() }, memory, "a computer", vault = vault)
        val content =
            WizardContent(
                CataloguePages(ledger, { TEST_DEVICE }) { Catalogue({ error("There is no network") }) },
                setup.places,
                SourcePages(database, folders) { TEST_DEVICE },
                vault,
                currency = "GBP",
                timeZone = "Europe/London",
                folders = false,
                connections = setup.connections.takeIf { connections },
            )
        return WizardPages(ledger, clouds, null, memory, setup.places) to content
    }
}

class WizardScreensTest {
    private fun computer(test: (Computer) -> Unit) {
        val computer = Computer()
        try {
            test(computer)
        } finally {
            runBlocking {
                computer.databases.close()
                computer.ledgers.delete()
            }
        }
    }

    @Test
    fun `a first database is made without a question`() =
        computer { computer ->
            runComposeUiTest {
                setContent { MoneyTheme { StartScreen(computer.start, computer.vault, { null }, { null }) } }
                waitForText("From Money Manager 1")
                click("Start")
                waitUntil(timeoutMillis = SLOW) { computer.databases.current.value != null }
            }
        }

    @Test
    fun `the steps are walked to the end and finishing records it`() =
        computer { computer ->
            runBlocking { computer.start.start() }
            val wizard = computer.wizard()
            var done = false
            runComposeUiTest {
                setContent { MoneyTheme { WizardScreen(wizard.first, wizard.second) { done = true } } }
                waitForText("Try again")
                click("Skip")
                waitForText("There are no currencies yet")
                click("Finish")
                waitUntil(timeoutMillis = SLOW) { done }
            }
            assertTrue(runBlocking { StatusQueries(computer.ledger.database).status().setUp })
        }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `the start and every step can be used on a phone by keyboard in large type`() =
        computer { computer ->
            runDesktopComposeUiTest(360, 760) {
                onAPhoneInLargeType { StartScreen(computer.start, computer.vault, { null }, { null }) }
                waitForText("Start")
                assertEquals(emptyList(), wrong())
            }
            runBlocking { computer.start.start() }
            val wizard = computer.wizard()
            var done = false
            runDesktopComposeUiTest(360, 760) {
                onAPhoneInLargeType { WizardScreen(wizard.first, wizard.second) { done = true } }
                waitForText("Try again")
                assertEquals(emptyList(), wrong())
                click("Skip")
                waitForText("There are no currencies yet")
                assertEquals(emptyList(), wrong())
                click("Finish")
                waitUntil(timeoutMillis = SLOW) { done }
            }
        }

    @Test
    fun `a Drive folder can be added during setup without local folders`() =
        computer { computer ->
            runBlocking { computer.start.start() }
            val drive =
                FolderSources(
                    local = { error("No local folders") },
                    drive = { ref ->
                        object : ImportFileSource {
                            override suspend fun list(): List<ImportFileEntry> = emptyList()

                            override suspend fun listSubfolders(): List<ImportSubfolder> =
                                if (ref == "root") listOf(ImportSubfolder("statements-id", "Statements")) else emptyList()

                            override suspend fun download(fileRef: String): ByteArray = error("No files")
                        }
                    },
                )
            val [pages, content] = computer.wizard(drive)
            runComposeUiTest {
                setContent { MoneyTheme { WizardScreen(pages, content) {} } }
                waitForText("Try again")
                click("Next")
                waitForText("There are no currencies yet")
                click("Next")
                click("Add a Google Drive folder…")
                click("Cancel")
                click("Add a Google Drive folder…")
                click("My Drive")
                click("Statements")
                click("Choose Statements")
                waitUntil(timeoutMillis = SLOW) { onAllNodesWithText("My Drive/Statements").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(emptyList(), onAllNodesWithText("Add a folder…").fetchSemanticsNodes())
            }
            assertEquals("My Drive/Statements", runBlocking { pages.folders().single().path })
        }

    @Test
    fun `a saved login in the open credentials file is a connection of the wizard`() =
        computer { computer ->
            val bank = builtInStrategies.first { it.api != null }
            runBlocking {
                computer.start.start()
                computer.vault.create("a.credentials", "secret")
                computer.vault.update("Save") {
                    it.withApiCredential(
                        StoredApiCredential(strategyName = bank.name, token = "", createdAtEpochMillis = 1, connectionName = "Mine"),
                    )
                }
            }
            val wizard = computer.wizard(connections = true)
            runComposeUiTest {
                setContent { MoneyTheme { WizardScreen(wizard.first, wizard.second) {} } }
                waitForText("✓ Connections")
                click("Skip")
                waitForText("There are no currencies yet")
                click("Skip")
                waitForText("Mine")
            }
        }

    @Test
    fun `the whole wizard can be skipped`() =
        computer { computer ->
            runBlocking { computer.start.start() }
            val wizard = computer.wizard()
            var done = false
            runComposeUiTest {
                setContent { MoneyTheme { WizardScreen(wizard.first, wizard.second) { done = true } } }
                click("Skip setup")
                waitUntil(timeoutMillis = SLOW) { done }
            }
            assertTrue(runBlocking { StatusQueries(computer.ledger.database).status().setUp })
        }
}
