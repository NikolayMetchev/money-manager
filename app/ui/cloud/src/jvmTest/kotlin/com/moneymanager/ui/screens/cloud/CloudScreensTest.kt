package com.moneymanager.ui.screens.cloud

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.importer.createCategory
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.remotestorage.sync.CloseQuestion
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.session.Databases
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
import com.moneymanager.ui.components.MoneyTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.time.Clock

private const val SLOW = 30_000L
private const val PASSWORD = "correct horse"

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

/** A computer whose open database has a copy in the cloud that lacks its last change. */
private class Computer(
    private val scope: CoroutineScope,
    val ledgers: TestLedgers = testLedgers(),
) {
    private val settings = MapSettings()
    val cloud = InMemoryCloud()
    private val clouds = CloudDatabases(ledgers.store, settings, cloud, { "a computer" })
    val databases = Databases(ledgers.store, settings, clouds)

    suspend fun changed(): CloseQuestion {
        val ledger = databases.create(ledgers.location)
        clouds.connect(ledger, CloudAccount(InMemoryCloud.ID), "Household", PASSWORD)
        ledger.database.createCategory("Holidays", null, Clock.System.now().onTestDevice())
        // The app was started again, so no password is in memory.
        databases.close()
        val again = CloudDatabases(ledgers.store, settings, cloud, { "a computer" })
        val reopened = Databases(ledgers.store, settings, again)
        val _ = reopened.open(ledgers.location)
        restarted = CloudPages(reopened, again, DeviceMemory(settings), scope) to reopened
        return checkNotNull(restarted.first.closeQuestion())
    }

    lateinit var restarted: Pair<CloudPages, Databases>
}

class CloudScreensTest {
    private fun closing(test: ComposeUiTest.(Computer) -> Unit) {
        val scope = CoroutineScope(Dispatchers.Default)
        val computer = Computer(scope)
        try {
            val question = runBlocking { computer.changed() }
            runComposeUiTest {
                var closed: String? = "open"
                setContent {
                    MoneyTheme {
                        CloseDialog(computer.restarted.first, question, onCancel = {}) { closed = it }
                    }
                }
                waitForText("There are changes here")
                test(computer)
                waitUntil(timeoutMillis = SLOW) { computer.restarted.second.current.value == null && closed == null }
                assertNull(closed)
            }
        } finally {
            runBlocking {
                computer.restarted.second.close()
                computer.ledgers.delete()
                scope.cancel()
            }
        }
    }

    @Test
    fun `closing asks for the password to encrypt the upload and closes on Enter`() =
        closing { _ ->
            val field = onNode(hasContentDescription("Password of the copy"))
            field.assertIsFocused()
            field.performKeyInput { pressKey(Key.Enter) }
            waitForText("There are changes here")
            field.performTextInput(PASSWORD)
            field.performKeyInput { pressKey(Key.Enter) }
        }

    @Test
    fun `closing without uploading asks for no password`() =
        closing { _ ->
            click("Close, and upload later")
            waitUntil(timeoutMillis = SLOW) {
                onAllNodes(hasContentDescription("Password of the copy")).fetchSemanticsNodes().isEmpty()
            }
            click("Close")
        }
}
