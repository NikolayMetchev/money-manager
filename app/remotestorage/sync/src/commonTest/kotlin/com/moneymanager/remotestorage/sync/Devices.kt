package com.moneymanager.remotestorage.sync

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerStore
import com.moneymanager.importer.createCategory
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.session.Databases
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Clock

internal const val PASSWORD = "correct horse"
internal const val NAME = "Household"
internal val ACCOUNT = CloudAccount(InMemoryCloud.ID)

internal class MapSettings : LocalSettings {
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

    fun everything(): String = values.values.joinToString()
}

/** One computer or phone: its own database file and settings, and the cloud that all of them share. */
internal class Device(
    private val cloud: InMemoryCloud,
    private val ledgers: TestLedgers = testLedgers(),
    val settings: MapSettings = MapSettings(),
    val name: String = "a device",
) {
    val store: LedgerStore = ledgers.store
    val location = ledgers.location
    var clouds = CloudDatabases(store, settings, cloud, { name })
        private set
    var databases = Databases(store, settings, clouds)
        private set

    val ledger: Ledger get() = checkNotNull(databases.current.value)

    suspend fun create(): Ledger = databases.create(location)

    suspend fun connect() {
        clouds.connect(ledger, ACCOUNT, NAME, PASSWORD)
    }

    suspend fun openFromCloud() {
        val copy =
            clouds
                .browse(ACCOUNT)
                .single { it.name == NAME }
                .copies
                .single()
        databases.open(clouds.openFromCloud(ACCOUNT, copy, location, PASSWORD))
    }

    /** The app is started again: no password is in memory and nothing is open. */
    suspend fun restart() {
        databases.close()
        clouds = CloudDatabases(store, settings, cloud, { name })
        databases = Databases(store, settings, clouds)
    }

    suspend fun add(category: String) {
        ledger.database.createCategory(category, null, Clock.System.now().onTestDevice())
    }

    /** Another program on this device adds [category] to the same file. */
    suspend fun addFromAnotherProgram(category: String) {
        store.open(location).use { it.database.createCategory(category, null, Clock.System.now().onTestDevice()) }
    }

    suspend fun categories(): List<String> =
        ledger.database.read.categoriesQueries
            .activeCategories()
            .awaitAsList()
            .map { it.name }
            .sorted()

    /** The databases that were set aside here. A browser lists every database, so other tests' are among them. */
    suspend fun setAside(): List<String> = databases.known().filter { " set aside " in it }

    suspend fun categoriesAt(location: String): List<String> =
        store.open(location).use { ledger ->
            ledger.database.read.categoriesQueries
                .activeCategories()
                .awaitAsList()
                .map { it.name }
                .sorted()
        }

    suspend fun delete() {
        databases.close()
        setAside().forEach { store.delete(it) }
        ledgers.delete()
    }
}

// In real time: under a test's virtual clock a timeout expires while the browser is still doing real work off the
// test dispatcher, as closing's wait for the cloud did.
internal suspend fun withDevices(block: suspend (InMemoryCloud, Device, Device) -> Unit) {
    withContext(Dispatchers.Default) {
        val cloud = InMemoryCloud()
        val first = Device(cloud, name = "Jo's laptop")
        val second = Device(cloud, name = "Jo's phone")
        try {
            block(cloud, first, second)
        } finally {
            first.delete()
            second.delete()
        }
    }
}
