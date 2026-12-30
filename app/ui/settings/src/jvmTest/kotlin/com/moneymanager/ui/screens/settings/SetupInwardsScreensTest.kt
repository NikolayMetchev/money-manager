package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.compose.filepicker.FilePickerResult
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.setup.STRATEGY_FOLDER
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.setup.SharingPages
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.components.MoneyTheme
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.screens.why.EntityEvidence
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val AT = Instant.parse("2026-12-20T00:00:00Z")

private class Kept : LocalSettings {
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

private fun ComposeUiTest.shows(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.choose(text: String) {
    shows(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

private fun strategy(bank: String): String =
    """{"name":"Example Bank","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[{"then":{"time":{"read":"{Date}",
    "formats":["yyyy-MM-dd"]},"lines":{"own":{"is":"own","account":{"name":"$bank"},"asset":{"currency":"GBP"},
    "amount":"{Amount}"},"other":{"is":"claimed","account":{"name":"Shop"}}}}}]}"""

class SetupInwardsScreensTest {
    private val cloud = InMemoryCloud()

    private fun app(test: ComposeUiTest.(SetupPages) -> Unit) {
        runBlocking {
            withTestLedger { ledger ->
                generateSampleData(ledger.database, SampleSize(0), seed = 1, now = AT)
                var later = 0L
                val stamp = { Instant.fromEpochMilliseconds(AT.toEpochMilliseconds() + ++later).onTestDevice() }
                val memory = DeviceMemory(Kept())
                val sharing = SharingPages(ledger.database, memory.device, CloudAccount(InMemoryCloud.ID), cloud)
                val pages = SetupPages(ledger, stamp, memory, "desk", vault = unlockedCredentialVault(), sharing = sharing)
                val evidence = EntityEvidence(WhyPages(ledger, stamp))
                runComposeUiTest {
                    setContent { AppFrame(listOf(SetupScreens(pages, evidence)), Place.SET_UP) }
                    shows("This database")
                    test(pages)
                }
            }
        }
    }

    @Test
    fun `strategies are in two groups and the unused one opens and closes`() =
        app { pages ->
            runBlocking { pages.strategies.add(strategy("Bank")) }
            choose("Strategies")
            shows("Not used yet")
            check(onAllNodesWithText("Example Bank").fetchSemanticsNodes().isEmpty())
            choose("Not used yet")
            shows("Example Bank")
            choose("Not used yet")
            waitUntil { onAllNodesWithText("Example Bank").fetchSemanticsNodes().isEmpty() }
        }

    @Test
    fun `a strategy that both sides changed offers to keep this one or take that one`() =
        app { pages ->
            runBlocking {
                // Shared once, then changed on each side.
                val sharing = checkNotNull(pages.sharing)
                pages.strategies.add(strategy("Bank"))
                sharing.turnOn()
                val folder = cloud.folder(STRATEGY_FOLDER)
                val shared = folder.list().single { it.name == "Example Bank.json" }
                folder
                    .upload(
                        shared.id,
                        shared.name,
                        folder
                            .download(shared.id)
                            .decodeToString()
                            .replace("\"Bank\"", "\"Joint\"")
                            .encodeToByteArray(),
                    )
                pages.strategies.add(strategy("Current"))
            }
            choose("Strategies")
            choose("Compare")
            shows("Keep this one")
            shows("Take that one")
            choose("Take that one")
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Differ from the shared ones").fetchSemanticsNodes().isEmpty() }
            val file = runBlocking { pages.strategies.export("Example Bank") }
            check("Joint" in file.orEmpty())
        }

    @Test
    fun `a connection is added in two steps and has a page`() =
        app { pages ->
            val provider =
                runBlocking { checkNotNull(pages.connections).providers().first { it.secrets.size == 1 && !it.signs } }
            choose("Connections")
            choose("Add a connection")
            shows("Which bank or exchange?")
            waitUntil(timeoutMillis = 30_000) {
                onAllNodes(hasText(provider.strategy) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
            }
            // The list behind may have a connection of the same name, and the dialog is on top of it.
            onAllNodes(hasText(provider.strategy) and hasClickAction()).onLast().performClick()
            shows("Name of the connection")
            shows("From a file…")
            onAllNodes(hasSetTextAction()).onLast().performTextInput("test-token")
            onAllNodes(hasText("Add") and hasClickAction()).onLast().performClick()
            shows("Not downloaded yet")
            choose("Not downloaded yet")
            shows("Replace the secrets")
            shows("Nothing has been downloaded yet")
            choose("Replace the secrets")
            shows("From a file…")
        }

    @Test
    fun `a picked key file fills the secret field and names the file`() =
        runComposeUiTest {
            val secret = mutableStateOf("previous value")
            val contents = "test-key\nsecond line\n"
            var picked: FilePickerResult? = null
            setContent {
                MoneyTheme {
                    SecretField("Private key", secret.value, rememberPicker = { onPicked -> { onPicked(picked) } }) {
                        secret.value = it
                    }
                }
            }
            choose("From a file…")
            runOnIdle {
                assertEquals("previous value", secret.value)
                picked = FilePickerResult("key.pem", contents)
            }
            choose("From a file…")
            shows("Loaded from key.pem")
            runOnIdle { assertEquals(contents, secret.value) }
        }

    @Test
    fun `the folders list leads to the folders and offers adding one`() =
        app {
            choose("Folders")
            shows("file")
            shows("Add a folder on this device")
        }
}
