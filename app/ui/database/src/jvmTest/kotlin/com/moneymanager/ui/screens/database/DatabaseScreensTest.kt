package com.moneymanager.ui.screens.database

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import com.moneymanager.credentialvault.testing.TEST_VAULT_PASSWORD
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.database.FileLedgerStore
import com.moneymanager.database.ownCheck
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.database.CredentialsPages
import com.moneymanager.presenter.database.DatabasePages
import com.moneymanager.presenter.database.DatabasesPages
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.CredentialBackup
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.session.Databases
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertFalse

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

private fun ComposeUiTest.typeOther() = onAllNodes(hasSetTextAction()).onLast().performTextInput("other")

/** Shows [page] of [screens] where the frame would show a list, so that nothing has to be clicked to reach it. */
private class Only(
    private val screens: Screens,
    private val page: PageRef,
) : Screens {
    override fun list(place: Place): PaneContent? = screens.page(page)
}

@OptIn(ExperimentalPathApi::class)
class DatabaseScreensTest {
    private fun app(
        page: SetupPage,
        cloudKeys: InMemoryCloud = InMemoryCloud(),
        outside: DatabaseOutside = DatabaseOutside(),
        test: ComposeUiTest.(Path) -> Unit,
    ) {
        val folder = Files.createTempDirectory("databases")
        val settings = InMemoryLocalSettings()
        val store = FileLedgerStore(Dispatchers.Unconfined)
        val cloud = CloudDatabases(store, settings, InMemoryCloud(), { "a computer" })
        val databases = Databases(store, settings, cloud)
        val vault = inMemoryCredentialVault()
        val places =
            object : Places {
                override suspend fun newLocation() = folder.resolve("money.db").toString()

                override suspend fun locationFor(name: String) = folder.resolve("$name.db").toString()
            }
        val account = CloudAccount(InMemoryCloud.ID)
        runBlocking {
            databases.create(folder.resolve("other.db").toString())
            databases.create(places.newLocation())
            vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
        }
        val scope = CoroutineScope(Dispatchers.Default)
        val memory = DeviceMemory(settings)
        val ledger = checkNotNull(databases.current.value)
        val database =
            DatabasePages(
                ledger,
                memory.database(ledger.location),
                OwnCheck { ledger.ownCheck() },
                CloudPages(databases, cloud, memory, scope),
                account,
            )
        val list = DatabasesPages(databases, cloud, StartPages(databases, cloud, places, account), places, scope)
        val backup = CredentialBackup(vault, cloudKeys, settings)
        val screens = DatabaseScreens(database, list, CredentialsPages(vault, backup, account), outside)
        try {
            runComposeUiTest {
                setContent { AppFrame(listOf(Only(screens, SetupRef(page)))) }
                test(folder)
            }
        } finally {
            runBlocking { databases.close() }
            folder.deleteRecursively()
        }
    }

    @Test
    fun `a database is deleted once its name is typed`() =
        app(SetupPage.DATABASES) { folder ->
            click("Delete…")
            waitForText("no copy in the cloud")
            onAllNodes(hasText("Delete") and hasClickAction()).onLast().assertIsNotEnabled()
            typeOther()
            onAllNodes(hasText("Delete") and hasClickAction()).onLast().performClick()
            waitUntil(timeoutMillis = 30_000) { !folder.resolve("other.db").exists() }
            assertFalse(folder.resolve("other.db").exists())
        }

    @Test
    fun `the card of the database tells what takes up space and tidies it`() =
        app(SetupPage.DATABASE) {
            waitForText("accounts of ours")
            click("What takes up space")
            waitForText("The history")
            onAllNodes(hasText("Tidy up") and hasClickAction()).onFirst().performScrollTo().performClick()
            waitForText("Tidied up")
        }

    @Test
    fun `a copy in the cloud is set up with a password typed twice`() =
        app(SetupPage.DATABASE) {
            waitForText("Upload compression")
            val level = onAllNodes(hasText("9") and hasClickAction()).onFirst()
            level.performClick().assertIsSelected()
            click("Keep a copy in the cloud")
            waitForText("A forgotten password")
            onAllNodes(hasText("Keep a copy") and hasClickAction()).onLast().assertIsNotEnabled()
            onAllNodes(hasSetTextAction()).let { fields ->
                fields[1].performTextInput("correct horse")
                fields[2].performTextInput("correct horse")
            }
            onAllNodes(hasText("Keep a copy") and hasClickAction()).onLast().performClick()
            waitForText("Google Drive, as \"money\"")
            waitForText("Uploaded")
        }

    @Test
    fun `the credentials file is locked from its page`() =
        app(SetupPage.CREDENTIALS) {
            waitForText("Unlocked")
            click("Lock now")
            waitForText("Unlock")
        }

    @Test
    fun `another credentials file is chosen and asks for its password`() =
        app(SetupPage.CREDENTIALS, outside = DatabaseOutside(chooseVault = { "elsewhere.credentials" })) {
            click("Open another file…")
            waitForText("elsewhere.credentials")
            onAllNodes(hasSetTextAction()).onLast().performTextInput("its password")
            click("Use it")
            waitForText("That password doesn't open it")
        }

    @Test
    fun `the credentials file is backed up from its page`() {
        val keys = InMemoryCloud()
        app(SetupPage.CREDENTIALS, keys) {
            click("Turn on")
            waitForText("Up to date")
            keys.offline = true
            click("Back up now")
            waitForText("Not backed up")
            keys.offline = false
            keys.signInRefused = true
            click("Back up now")
            waitForText("Sign in again")
            onAllNodes(hasText("Sign in") and hasClickAction()).onFirst().performScrollTo().performClick()
            waitForText("Up to date")
            click("Stop backing up")
            waitForText("Turn on")
        }
    }

    @Test
    fun `a backup with another password is joined once that is typed`() {
        val keys = InMemoryCloud()
        runBlocking {
            val elsewhere = inMemoryCredentialVault()
            elsewhere.create(checkNotNull(elsewhere.defaultPath()), "another password")
            CredentialBackup(elsewhere, keys, InMemoryLocalSettings()).turnOn(CloudAccount(InMemoryCloud.ID))
        }
        app(SetupPage.CREDENTIALS, keys) {
            click("Turn on")
            waitForText("The backup has another password")
            click("Type its password")
            onAllNodes(hasSetTextAction()).onLast().performTextInput("not it")
            click("Join them")
            waitForText("isn't the backup's password")
            click("Type its password")
            onAllNodes(hasSetTextAction()).onLast().performTextInput("another password")
            click("Join them")
            waitForText("they were joined")
        }
    }
}
