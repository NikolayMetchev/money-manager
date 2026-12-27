package com.moneymanager.test.di

import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import com.moneymanager.credentialvault.testing.InMemoryVaultStorage
import com.moneymanager.database.LedgerStore
import com.moneymanager.di.params.AppParams
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.strategycatalog.Catalogue
import com.moneymanager.test.database.PAID_TIME
import com.moneymanager.test.database.TEST_DEVICE
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.TimeZone
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** A clock that is a millisecond later each time that it is read, so that no two changes are at one time. */
class TickingClock(
    start: Instant,
) : Clock {
    private var latest = start

    override fun now(): Instant {
        latest += 1.milliseconds
        return latest
    }
}

/** No test reaches a server. */
val NO_SERVER = HttpTransport { error("No server in this test") }

/** Files that only the test sees, each name once. */
fun temporaryFile(name: String): String = Path(SystemTemporaryDirectory, "money-manager-${Random.nextLong().toULong()}-$name").toString()

/** Where databases that the app makes go, so that none is made in the app's own folder. */
class TemporaryPlaces : Places {
    val made = mutableListOf<String>()

    override suspend fun newLocation(): String = locationFor("money")

    override suspend fun locationFor(name: String): String = temporaryFile("$name.db").also(made::add)
}

/** The device's folders, and no Google Drive. */
fun noDriveFolders(): FolderSources = FolderSources({ LocalFolderImportFileSource(it) }, { error("No Drive in this test") })

/**
 * What a test tells the app's graph: the platform's own databases, and everything beside them in memory. A test says
 * only what it is about.
 */
fun testAppParams(
    scope: CoroutineScope,
    store: LedgerStore,
    settings: LocalSettings = InMemoryLocalSettings(),
    cloud: InMemoryCloud = InMemoryCloud(),
    account: CloudAccount? = null,
    places: Places = TemporaryPlaces(),
    published: HttpTransport = NO_SERVER,
    deviceName: String = TEST_DEVICE.name,
    clock: Clock = TickingClock(PAID_TIME.time),
    folders: FolderSources = noDriveFolders(),
    beforeReplacing: suspend () -> Boolean = { true },
): AppParams =
    AppParams(
        settings = settings,
        store = store,
        vaultStorage = InMemoryVaultStorage(),
        vaultPath = { "$it.vault" },
        cloudProviders = { cloud },
        account = account,
        deviceName = deviceName,
        scope = scope,
        places = places,
        folderSources = { folders },
        catalogue = { Catalogue(published, "https://example.invalid") },
        http = { NO_SERVER },
        beforeReplacing = beforeReplacing,
        clock = clock,
        zone = TimeZone.UTC,
    )
