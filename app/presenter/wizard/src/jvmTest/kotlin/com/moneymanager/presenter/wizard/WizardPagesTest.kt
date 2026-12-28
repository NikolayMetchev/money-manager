package com.moneymanager.presenter.wizard

import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.LAST_PLACE
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.status.Connected
import com.moneymanager.query.StatusQueries
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.session.Databases
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock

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

/** A computer that has no database yet. */
private class Computer(
    cloud: InMemoryCloud,
    private val account: CloudAccount?,
    private val ledgers: TestLedgers = testLedgers(),
) {
    private val settings = MapSettings()
    val memory = DeviceMemory(settings)
    val clouds = CloudDatabases(ledgers.store, settings, cloud, { "a computer" })
    val databases = Databases(ledgers.store, settings, clouds)

    val ledger get() = checkNotNull(databases.current.value)

    fun start(gone: String? = null) =
        StartPages(
            databases,
            clouds,
            object : Places {
                override suspend fun newLocation() = ledgers.location

                override suspend fun locationFor(name: String) = ledgers.location
            },
            account,
            gone,
        )

    fun wizard(): WizardPages {
        val setup = SetupPages(ledger, { Clock.System.now().onTestDevice() }, memory, "a computer")
        return WizardPages(ledger, clouds, account, memory, setup.places)
    }

    suspend fun delete() {
        databases.close()
        ledgers.delete()
    }
}

class WizardPagesTest {
    private fun computers(
        account: CloudAccount? = CloudAccount(InMemoryCloud.ID),
        block: suspend (Computer, Computer) -> Unit,
    ) = runBlocking {
        val cloud = InMemoryCloud()
        val first = Computer(cloud, account)
        val second = Computer(cloud, account)
        try {
            block(first, second)
        } finally {
            first.delete()
            second.delete()
        }
    }

    @Test
    fun `a new database is offered every step and finishing records it`() =
        computers { first, _ ->
            assertEquals(Opened.Done, first.start().start())
            val pages = first.wizard()
            val wizard = pages.wizard()
            // Nothing downloads yet, so there is no step for connections.
            assertEquals(WizardStep.entries - WizardStep.CONNECTIONS, wizard.steps)
            assertEquals(setOf(WizardStep.DATABASE), wizard.done)
            assertFalse(StatusQueries(first.ledger.database).status().setUp)
            first.memory.device[LAST_PLACE] = Place.ACCOUNTS

            pages.finish()

            assertTrue(StatusQueries(first.ledger.database).status().setUp)
            assertEquals(Place.OVERVIEW, first.memory.device[LAST_PLACE])
        }

    @Test
    fun `without a cloud there is no step for a copy`() =
        computers(account = null) { first, _ ->
            val _ = first.start().start()
            assertFalse(WizardStep.CLOUD in first.wizard().wizard().steps)
            assertFalse(first.start().hasCloud)
        }

    @Test
    fun `a copy kept in the cloud can be opened on another computer`() =
        computers { first, second ->
            val _ = first.start().start()
            val pages = first.wizard()
            val name = pages.suggestedName()
            assertEquals(Connected.Done, pages.connect(name, PASSWORD))
            assertFalse(WizardStep.CLOUD in pages.wizard().steps)

            val start = second.start()
            val database =
                start
                    .browse()
                    .getOrThrow()
                    .single { it.name == name }
            assertEquals(Opened.WrongPassword, start.openFromCloud(database, "wrong"))
            assertEquals(Opened.Done, start.openFromCloud(database, PASSWORD))
            assertNotNull(second.databases.current.value)
        }

    @Test
    fun `a name that is taken is said`() =
        computers { first, second ->
            val _ = first.start().start()
            val _ = first.wizard().connect("Household", PASSWORD)
            val _ = second.start().start()
            assertEquals(Connected.NameTaken, second.wizard().connect("Household", PASSWORD))
            assertEquals(Connected.Done, second.wizard().connect("Household", PASSWORD, replace = true))
        }

    @Test
    fun `a file that is not there is refused`() =
        computers { first, _ ->
            assertIs<Opened.Failed>(first.start().openFile("/nowhere/at/all.db"))
        }

    @Test
    fun `only a device that looks for version 1 names its database`() =
        runBlocking {
            val plain =
                object : Places {
                    override suspend fun newLocation() = "money.db"

                    override suspend fun locationFor(name: String) = name
                }

            assertEquals(null, plain.version1)
            // Whether this computer has one is its own affair: what is named is version 1's file and no other.
            assertEquals(true, AppFolderPlaces.version1?.endsWith("money_manager.db") != false)
        }
}
