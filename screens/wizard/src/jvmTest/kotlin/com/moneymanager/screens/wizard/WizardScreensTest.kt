package com.moneymanager.screens.wizard

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.cloud.CloudDatabases
import com.moneymanager.core.queries.StatusQueries
import com.moneymanager.core.session.Databases
import com.moneymanager.core.strategy.Catalogue
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.setup.CataloguePages
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.wizard.Places
import com.moneymanager.pages.wizard.StartPages
import com.moneymanager.pages.wizard.WizardPages
import com.moneymanager.screens.parts.MoneyTheme
import com.moneymanager.test.core.cloud.InMemoryCloud
import com.moneymanager.test.core.db.TEST_DEVICE
import com.moneymanager.test.core.db.TestLedgers
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.testLedgers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Clock

private const val SLOW = 30_000L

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
                override suspend fun newLocation() = ledgers.location

                override suspend fun locationFor(name: String) = ledgers.location
            },
            account = null,
        )

    fun wizard(): Pair<WizardPages, WizardContent> {
        val database = ledger.database
        val memory = DeviceMemory(settings)
        val setup = SetupPages(database, { Clock.System.now().onTestDevice() }, memory, "a computer")
        val content =
            WizardContent(
                CataloguePages(database, { TEST_DEVICE }) { Catalogue({ error("There is no network") }) },
                setup.places,
                SourcePages(database) { TEST_DEVICE },
                currency = "GBP",
                timeZone = "Europe/London",
                folders = false,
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
