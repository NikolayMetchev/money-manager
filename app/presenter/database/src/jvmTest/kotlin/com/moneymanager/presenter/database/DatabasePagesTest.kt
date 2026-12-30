package com.moneymanager.presenter.database

import com.moneymanager.credentialvault.StoredApiCredential
import com.moneymanager.credentialvault.StoredGoogleAccount
import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import com.moneymanager.credentialvault.testing.TEST_VAULT_PASSWORD
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.database.FileLedgerStore
import com.moneymanager.database.ownCheck
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.presenter.wizard.Opened
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.remotestorage.sync.BackupState
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.CredentialBackup
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.session.Databases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val PASSWORD = "correct horse"

/** A computer with its databases in a folder of its own. */
private class Computer(
    scope: CoroutineScope,
) {
    val folder: Path = Files.createTempDirectory("databases")
    private val settings = InMemoryLocalSettings()
    val memory = DeviceMemory(settings)
    private val store = FileLedgerStore()
    val cloud = CloudDatabases(store, settings, InMemoryCloud(), { "a computer" })
    val databases = Databases(store, settings, cloud)
    val vault = inMemoryCredentialVault()
    var problem: String? = null
    val splashEvents = mutableListOf<Pair<String, String?>>()

    private val places =
        object : Places {
            override suspend fun newLocation() = path("money")

            override suspend fun locationFor(name: String) = path(name)
        }

    val account = CloudAccount(InMemoryCloud.ID)

    val list =
        DatabasesPages(
            databases,
            cloud,
            StartPages(databases, cloud, places, account),
            places,
            scope,
            beforeLeaving = { problem },
            openingSplash = {
                splashEvents += "shown" to databases.current.value?.location
                AutoCloseable { splashEvents += "closed" to databases.current.value?.location }
            },
        )

    fun path(name: String) = folder.resolve("$name.db").toString()

    val ledger get() = checkNotNull(databases.current.value)

    fun card(): DatabasePages {
        val remembered = memory.database(ledger.location)
        val open = ledger
        val check = OwnCheck(ran = { remembered.rememberCheck(LocalDate(2026, 2, 5), it) }) { open.ownCheck() }
        val cloudPages = CloudPages(databases, cloud, memory, CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
        return DatabasePages(open, remembered, check, cloudPages, account)
    }
}

@OptIn(ExperimentalPathApi::class)
class DatabasePagesTest {
    private fun computer(block: suspend (Computer) -> Unit) =
        runBlocking {
            val computer = Computer(this)
            try {
                block(computer)
            } finally {
                computer.databases.close()
                computer.folder.deleteRecursively()
            }
        }

    @Test
    fun `switching shows the splash until the other database opens`() =
        computer { computer ->
            val destination = computer.path("other")
            val current = computer.path("money")
            computer.databases.create(destination)
            computer.databases.create(current)

            assertEquals(Opened.Done, computer.list.switchTo(destination))
            val expected: List<Pair<String, String?>> = listOf("shown" to current, "closed" to destination)
            assertEquals(expected, computer.splashEvents)
        }

    @Test
    fun `a sample database is made beside the one in use and opened`() =
        computer { computer ->
            computer.databases.create(computer.path("money"))

            assertEquals(Opened.Done, computer.list.createSample())

            assertEquals(computer.path("Sample"), computer.ledger.location)
            val card = computer.card().card()
            assertEquals("Sample", card.name)
            assertContains(card.holds, "transactions")
            assertFalse("·  0 transactions" in card.holds)
            assertEquals(listOf("Sample", "money"), computer.list.list().map { it.name })
        }

    @Test
    fun `making sample data says why when it cannot be made`() =
        computer { computer ->
            computer.databases.create(computer.path("Sample"))
            computer.databases.create(computer.path("money"))

            assertIs<Opened.Failed>(computer.list.createSample())

            assertEquals(computer.path("money"), computer.ledger.location)
        }

    @Test
    fun `the check is run by hand and its last run is remembered`() =
        computer { computer ->
            computer.databases.create(computer.path("money"))
            val pages = computer.card()
            assertEquals("The app's own check hasn't run", pages.card().check)

            pages.check()

            assertEquals("The app's own check found nothing, 5 February", pages.card().check)
        }

    @Test
    fun `the parts that take up space are told and tidying gives space back`() =
        computer { computer ->
            computer.list.createSample()
            val pages = computer.card()

            val space = checkNotNull(pages.space())
            assertContains(space.map { it.label }, "The transactions")
            assertContains(space.map { it.label }, "The original files")

            assertContains(pages.tidyUp(), "Tidied up")
        }

    @Test
    fun `a locked database cannot be tidied but can be copied`() =
        computer { computer ->
            computer.list.createSample()
            computer.ledger.lockWrites("A newer copy is in the cloud.")
            val pages = computer.card()

            assertEquals("A newer copy is in the cloud.", pages.tidyUp())

            val copy = computer.path("copy")
            assertEquals(SaveOutcome.Saved(), pages.saveCopy(copy))
            assertEquals(Opened.Done, computer.list.switchTo(copy))
            assertFalse("·  0 transactions" in computer.card().card().holds)
        }

    @Test
    fun `a copy is not saved over the open database`() =
        computer { computer ->
            computer.databases.create(computer.path("money"))

            val done = computer.card().saveCopy(computer.path("money"))

            assertIs<SaveOutcome.Refused>(done)
        }

    @Test
    fun `one is taken off the list and its file stays`() =
        computer { computer ->
            computer.databases.create(computer.path("try"))
            computer.databases.create(computer.path("money"))
            val other = computer.list.list().single { !it.isOpen }

            assertEquals(SaveOutcome.Saved(), computer.list.forget(other))

            assertEquals(listOf("money"), computer.list.list().map { it.name })
            assertTrue(computer.folder.resolve("try.db").exists())
        }

    @Test
    fun `one is deleted only when its name is typed`() =
        computer { computer ->
            computer.databases.create(computer.path("try"))
            computer.databases.create(computer.path("money"))
            val other = computer.list.list().single { !it.isOpen }
            assertContains(computer.list.deletion(other).says, "no copy in the cloud")

            assertIs<SaveOutcome.Refused>(computer.list.delete(other, "money"))
            assertTrue(computer.folder.resolve("try.db").exists())

            assertEquals(SaveOutcome.Saved(), computer.list.delete(other, "try"))
            assertFalse(computer.folder.resolve("try.db").exists())
            assertEquals(listOf("money"), computer.list.list().map { it.name })
        }

    @Test
    fun `deleting one says whether the copy in the cloud has everything`() =
        computer { computer ->
            computer.databases.create(computer.path("home"))
            computer.cloud.connect(computer.ledger, computer.account, "Home", PASSWORD)
            computer.databases.create(computer.path("money"))
            val home = computer.list.list().single { it.name == "Home" }
            assertTrue(home.inCloud)

            assertContains(computer.list.deletion(home).says, "has everything")
        }

    @Test
    fun `the open database is neither deleted nor taken off the list`() =
        computer { computer ->
            computer.databases.create(computer.path("money"))
            val open = computer.list.list().single()

            assertIs<SaveOutcome.Refused>(computer.list.forget(open))
            assertIs<SaveOutcome.Refused>(computer.list.delete(open, "money"))
        }

    @Test
    fun `a file that was moved is not found until it is found again`() =
        computer { computer ->
            computer.databases.create(computer.path("try"))
            computer.databases.create(computer.path("money"))
            computer.folder.resolve("try.db").moveTo(computer.folder.resolve("moved.db"))
            val gone = computer.list.list().single { it.missing }
            assertContains(gone.says, "not found")

            assertEquals(SaveOutcome.Saved(), computer.list.find(gone, computer.path("moved")))

            assertEquals(listOf("money", "moved"), computer.list.list().map { it.name })
        }

    @Test
    fun `leaving waits for what is being done and says so`() =
        computer { computer ->
            computer.databases.create(computer.path("money"))
            computer.problem = "Something is still being saved"

            assertEquals(Opened.Failed("Something is still being saved"), computer.list.create(computer.path("new")))

            assertEquals(computer.path("money"), computer.ledger.location)
        }

    @Test
    fun `changes that the cloud hasn't are told before another is opened`() =
        computer { computer ->
            computer.databases.create(computer.path("home"))
            computer.cloud.connect(computer.ledger, computer.account, "Home", PASSWORD)
            assertFalse(computer.list.leavesChanges())

            computer.databases.close()
            computer.databases.create(computer.path("money"))

            assertFalse(computer.list.leavesChanges())
        }

    @Test
    fun `the list of set-up says what needs a person`() =
        computer { computer ->
            computer.databases.create(computer.path("money"))
            val rows = DeviceRows(computer.ledger, computer.card(), computer.list, computer.cloud, computer.vault)

            assertEquals("1", rows.row(SetupPage.DATABASES)?.says)
            assertEquals("No file yet", rows.row(SetupPage.CREDENTIALS)?.says)
            assertEquals(false, rows.row(SetupPage.DATABASE)?.attention)

            computer.cloud.connect(computer.ledger, computer.account, "Home", PASSWORD)
            assertContains(rows.row(SetupPage.DATABASE)?.says.orEmpty(), "in the cloud")
        }

    @Test
    fun `the credentials file says what is in it by name`() =
        runBlocking {
            val vault = inMemoryCredentialVault()
            val pages = CredentialsPages(vault)
            assertEquals("No file yet", pages.card(vault.state.value).stands)
            vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
            vault.update("test") {
                it
                    .withApiCredential(StoredApiCredential("Monzo", "token", 1))
                    .withGoogleAccount(StoredGoogleAccount("client", "refresh"))
            }

            val card = pages.card(vault.state.value)

            assertEquals("1 connection, 1 Google account", card.holds)
            assertEquals(listOf("Monzo"), card.connections)
            assertEquals(SaveOutcome.Saved(), pages.lock())
            assertEquals("Locked", pages.card(vault.state.value).stands)
            assertEquals(null, pages.card(vault.state.value).holds)
        }

    @Test
    fun `the password of the file is changed and the file moved`() =
        runBlocking {
            val vault = inMemoryCredentialVault()
            val pages = CredentialsPages(vault)
            vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)

            val empty = assertIs<SaveOutcome.Refused>(pages.changePassword(""))
            assertEquals("Password must not be empty", empty.reason)
            assertEquals(SaveOutcome.Saved(), pages.changePassword("another one"))
            assertEquals(SaveOutcome.Saved(), pages.move("/test/moved.credentials"))
            vault.lock()
            val locked = assertIs<SaveOutcome.Refused>(pages.changePassword("unavailable"))
            assertEquals("The credentials file stays locked, so nothing was changed", locked.reason)

            assertIs<SaveOutcome.Refused>(pages.useAnother("/test/moved.credentials", TEST_VAULT_PASSWORD))
            assertEquals(SaveOutcome.Saved(), pages.useAnother("/test/moved.credentials", "another one"))
        }

    @Test
    fun `the credentials file is backed up and no longer`() =
        runBlocking {
            val vault = inMemoryCredentialVault()
            vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
            val backup = CredentialBackup(vault, InMemoryCloud(), InMemoryLocalSettings())
            val pages = CredentialsPages(vault, backup, CloudAccount(InMemoryCloud.ID))
            assertTrue(pages.canTurnOnBackup)
            assertEquals(BackupState.Off, pages.backupState?.value)

            assertEquals(SaveOutcome.Saved(), pages.turnOnBackup())
            assertEquals(SaveOutcome.Saved(), pages.backUpNow())
            assertEquals(SaveOutcome.Saved(), pages.signInToBackup())
            assertEquals(BackupState.UpToDate(), pages.backupState?.value)
            assertEquals(SaveOutcome.Saved(), pages.turnOffBackup())

            assertEquals(BackupState.Off, pages.backupState?.value)
            assertFalse(CredentialsPages(vault).canTurnOnBackup)
        }
}
