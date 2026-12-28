package com.moneymanager.presenter.status

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.importer.createCategory
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.remotestorage.sync.CloseChoice
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.CloudLock
import com.moneymanager.remotestorage.sync.CloudState
import com.moneymanager.remotestorage.sync.CloudTrouble
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.session.Databases
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

private const val PASSWORD = "correct horse"
private const val NAME = "Household"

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

/** One computer: its own database file and settings, and the cloud that all of them share. */
private class Computer(
    cloud: InMemoryCloud,
    name: String,
    scope: CoroutineScope,
    val ledgers: TestLedgers = testLedgers(),
) {
    val settings = MapSettings()
    val clouds = CloudDatabases(ledgers.store, settings, cloud, { name })
    val databases = Databases(ledgers.store, settings, clouds)
    val pages = CloudPages(databases, clouds, DeviceMemory(settings), scope)

    suspend fun create() {
        val _ = databases.create(ledgers.location)
    }

    suspend fun connect() = clouds.connect(checkNotNull(databases.current.value), CloudAccount(InMemoryCloud.ID), NAME, PASSWORD)

    suspend fun openFromCloud() {
        val account = CloudAccount(InMemoryCloud.ID)
        val copy =
            clouds
                .browse(account)
                .single()
                .copies
                .single()
        val _ = databases.open(clouds.openFromCloud(account, copy, ledgers.location, PASSWORD))
    }

    suspend fun add(category: String) {
        checkNotNull(databases.current.value).database.createCategory(category, null, Clock.System.now().onTestDevice())
    }

    suspend fun categories(): List<String> =
        checkNotNull(databases.current.value)
            .database.read.categoriesQueries
            .activeCategories()
            .awaitAsList()
            .map { it.name }
}

class CloudPagesTest {
    private fun computers(block: suspend (Computer, Computer) -> Unit) =
        runBlocking {
            val cloud = InMemoryCloud()
            val scope = CoroutineScope(Dispatchers.Default)
            val laptop = Computer(cloud, "Jo's laptop", scope)
            val phone = Computer(cloud, "Jo's phone", scope)
            try {
                block(laptop, phone)
            } finally {
                laptop.databases.close()
                phone.databases.close()
                laptop.ledgers.delete()
                phone.ledgers.delete()
                scope.cancel()
            }
        }

    @Test
    fun `each way the database can stand has its words and its one button`() {
        val state = CloudState(location = "a", name = NAME, changed = false, agreed = null, comparison = null, lock = null, trouble = null)
        val lines = CloudLock.entries.map { cloudLines(state.copy(lock = it)) }
        assertEquals(CloudLock.entries.size, lines.mapNotNull { it.lock }.distinct().size)
        assertEquals(
            listOf(CloudOffer.DOWNLOAD, CloudOffer.CHOOSE, CloudOffer.CHOOSE, CloudOffer.LOOK_AGAIN, null),
            lines.map { it.button },
        )
        assertEquals(CloudOffer.SIGN_IN, cloudLines(state.copy(trouble = CloudTrouble.SIGN_IN_AGAIN)).offer)
        assertNull(cloudLines(state).lock)
    }

    @Test
    fun `the download of a locked database replaces the open copy`() =
        computers { laptop, phone ->
            laptop.create()
            laptop.connect()
            phone.openFromCloud()
            laptop.add("Holidays")
            assertEquals(CloudDone.Done, laptop.pages.upload())

            val seen = assertNotNull(phone.pages.look())
            assertEquals(CloudLock.NEWER_COPY, seen.lock)
            assertEquals(CloudOffer.DOWNLOAD, cloudLines(seen).button)
            assertEquals(CloudDone.Done, phone.pages.download())
            assertTrue("Holidays" in phone.categories())
        }

    @Test
    fun `the copy is not taken while what is being saved may not be left`() =
        computers { laptop, phone ->
            laptop.create()
            laptop.connect()
            phone.openFromCloud()
            laptop.add("Holidays")
            val _ = laptop.pages.upload()
            var asked = 0
            val waiting =
                CloudPages(phone.databases, phone.clouds, DeviceMemory(phone.settings), CoroutineScope(Dispatchers.Default)) {
                    asked++
                    false
                }
            val _ = waiting.look()

            assertEquals(CloudDone.Done, waiting.download())

            assertEquals(1, asked)
            assertFalse("Holidays" in phone.categories())
        }

    @Test
    fun `two copies that differ say what changed here and either can be kept`() =
        computers { laptop, phone ->
            laptop.create()
            laptop.connect()
            phone.openFromCloud()
            laptop.add("Holidays")
            val _ = laptop.pages.upload()
            phone.add("Garden")

            val copies = assertNotNull(phone.pages.twoCopies())
            assertTrue(copies.changedHere)
            assertTrue(copies.canKeepHere)
            assertEquals(1, copies.cloud.size)
            assertTrue("Jo's laptop" in copies.cloud.single().says)
            assertTrue(copies.here.isNotEmpty())

            assertEquals(CloudDone.Done, phone.pages.keepTheirs(copies.cloud.single().copy, several = false))
            assertTrue("Holidays" in phone.categories())
            assertFalse("Garden" in phone.categories())
        }

    @Test
    fun `keeping this device writes over the copy that was shown`() =
        computers { laptop, phone ->
            laptop.create()
            laptop.connect()
            phone.openFromCloud()
            laptop.add("Holidays")
            val _ = laptop.pages.upload()
            phone.add("Garden")

            val copies = assertNotNull(phone.pages.twoCopies())
            assertEquals(CloudDone.Done, phone.pages.keepMine(copies.cloud))
            assertTrue("Garden" in phone.categories())
        }

    @Test
    fun `closing asks only when the cloud lacks changes`() =
        computers { laptop, _ ->
            laptop.create()
            assertNull(laptop.pages.closeQuestion())
            laptop.connect()
            assertNull(laptop.pages.closeQuestion())
            laptop.add("Holidays")
            val question = assertNotNull(laptop.pages.closeQuestion())
            assertTrue(question.changed)
            assertNull(laptop.pages.close(CloseChoice(upload = true, keepLocal = true)))
            assertNull(laptop.databases.current.value)
        }

    @Test
    fun `a database to be removed once it is uploaded goes without a question`() =
        computers { laptop, _ ->
            laptop.create()
            laptop.connect()
            laptop.pages.removeOnClose = true
            assertNull(laptop.pages.closeQuestion())
            assertNull(laptop.databases.current.value)
            assertFalse(laptop.ledgers.store.exists(laptop.ledgers.location))
        }

    @Test
    fun `a mistyped password is noticed before anything is closed`(): Unit =
        runBlocking {
            val cloud = InMemoryCloud()
            val scope = CoroutineScope(Dispatchers.Default)
            val laptop = Computer(cloud, "Jo's laptop", scope)
            try {
                laptop.create()
                laptop.connect()
                assertEquals(CloudDone.WrongPassword, laptop.pages.unlocks("wrong"))
                assertEquals(CloudDone.Done, laptop.pages.unlocks(PASSWORD))
                assertNotNull(laptop.databases.current.value)
            } finally {
                laptop.databases.close()
                laptop.ledgers.delete()
                scope.cancel()
            }
        }
}
