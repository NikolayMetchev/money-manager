package com.moneymanager.tui

import com.jakewharton.mosaic.terminal.AnsiLevel
import com.jakewharton.mosaic.terminal.KeyboardEvent
import com.jakewharton.mosaic.terminal.Terminal
import com.jakewharton.mosaic.testing.TestMosaic
import com.jakewharton.mosaic.testing.runMosaicTest
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.UnlockRequest
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.importer.finishSetup
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.LAST_PLACE
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.session.Databases
import com.moneymanager.strategycatalog.Catalogue
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

// Real time, not runTest's virtual clock: databases open on real dispatchers while the test waits for frames.

/** Opens databases of the platform's own store, with everything beside them in memory. */
internal class FakeHost(
    private val startup: TestLedgers?,
    /** Closing this database reports a problem, as a refused cloud upload does. */
    private val refuseClosing: String? = null,
    /** Whether the databases have been through the wizard, which otherwise comes first. */
    private val setUp: Boolean = true,
    /** Where the person was last. */
    startsAt: Place = Place.ACCOUNTS,
    /** The cloud that databases and strategies can be kept in. */
    private val account: CloudAccount? = null,
    /** What the catalogue is read from. */
    private val published: HttpTransport = HttpTransport { error("No server in this test") },
) : TerminalHost {
    val store = (startup ?: testLedgers()).store
    private val settings = InMemoryLocalSettings().also { DeviceMemory(it).device[LAST_PLACE] = startsAt }
    val vault = inMemoryCredentialVault()
    val closed = mutableListOf<String>()
    val inCloud = InMemoryCloud()

    /** Where databases that the app makes go, so that none is made in the app's own folder. */
    val places = TemporaryPlaces()

    override suspend fun withDatabase(
        location: String?,
        prompter: DialogPrompter,
        use: suspend (OpenDatabase) -> Unit,
    ): String? =
        coroutineScope {
            val cloud = CloudDatabases(store, settings, inCloud, { TEST_DEVICE.name })
            val databases = Databases(store, settings, cloud)
            val wanted = location ?: checkNotNull(startup) { "No database to open" }.location
            val opened = if (store.exists(wanted)) databases.open(wanted) else databases.create(wanted)
            vault.bindToDatabase(opened.location)
            if (setUp) opened.database.finishSetup()
            val unlocking =
                launch {
                    vault.unlockRequest.filterNotNull().collect { request: UnlockRequest ->
                        val password = prompter.secret(request.reason)
                        val state = vault.state.value
                        when {
                            password == null -> vault.cancelUnlockRequest()
                            state is VaultState.NoFile -> vault.create(state.path, password)
                            else -> vault.unlock(password)
                        }
                    }
                }
            try {
                use(
                    OpenDatabase(
                        databases,
                        cloud,
                        vault,
                        DeviceMemory(settings),
                        { TEST_DEVICE },
                        { HttpTransport { error("No server in this test") } },
                        { ledger, device ->
                            FolderScanner(ledger.database, { LocalFolderImportFileSource(it) }, { error("No Drive in this test") }, device)
                        },
                        FolderSources({ LocalFolderImportFileSource(it) }),
                        { },
                        account = account,
                        providers = inCloud,
                        catalogue = { Catalogue(published, "https://example.invalid") },
                        places = places,
                        computersName = "This computer",
                    ),
                )
            } finally {
                unlocking.cancel()
                closed += opened.location
                databases.close()
            }
            "Didn't upload".takeIf { opened.location == refuseClosing }
        }

    override fun suggested(): String? = null
}

/** Files that only the test sees, each name once. */
internal fun temporaryFile(name: String): String =
    Path(SystemTemporaryDirectory, "money-manager-${Random.nextLong().toULong()}-$name").toString()

internal class TemporaryPlaces : Places {
    val made = mutableListOf<String>()

    override suspend fun newLocation(): String = locationFor("money")

    override suspend fun locationFor(name: String): String = temporaryFile("$name.db").also(made::add)
}

/** Runs the terminal on [startup] in a screen wide enough for a whole test database path. */
internal fun terminal(
    startup: TestLedgers?,
    setUp: Boolean = true,
    startsAt: Place = Place.ACCOUNTS,
    account: CloudAccount? = null,
    published: HttpTransport? = null,
    test: suspend TestMosaic<String>.(FakeHost, TerminalController) -> Unit,
) = runBlocking {
    val scope = this
    val host =
        if (published == null) {
            FakeHost(startup, setUp = setUp, startsAt = startsAt, account = account)
        } else {
            FakeHost(startup, setUp = setUp, startsAt = startsAt, account = account, published = published)
        }
    val controller = TerminalController(host)
    runMosaicTest {
        state.size.value = Terminal.Size(columns = 240, rows = 24)
        val running = scope.launch { controller.run() }
        setContentAndSnapshot { TerminalApp(controller) }
        try {
            test(host, controller)
        } finally {
            running.cancel()
        }
    }
}

internal suspend fun TestMosaic<String>.press(key: String) {
    sendKeyEvent(keyboardEvent(key))
    screen()
}

/** Sends [keys] before the screen redraws, as a fast typist or a paste does, so they all reach one composition. */
internal suspend fun TestMosaic<String>.pressTogether(vararg keys: String) {
    keys.forEach { sendKeyEvent(keyboardEvent(it)) }
    screen()
}

private fun keyboardEvent(key: String): KeyboardEvent {
    val codepoint =
        when (key) {
            "Enter" -> 13
            "Escape" -> 27
            "Tab" -> 9
            "Backspace" -> 127
            "ArrowUp" -> KeyboardEvent.Up
            "ArrowDown" -> KeyboardEvent.Down
            "PageUp" -> KeyboardEvent.PageUp
            "PageDown" -> KeyboardEvent.PageDown
            "Home" -> KeyboardEvent.Home
            "End" -> KeyboardEvent.End
            else -> key.single().code
        }
    return KeyboardEvent(codepoint)
}

internal suspend fun TestMosaic<String>.pressCtrl(key: Char) {
    sendKeyEvent(KeyboardEvent(key.code, modifiers = KeyboardEvent.ModifierCtrl))
    screen()
}

internal suspend fun TestMosaic<String>.type(text: String) = text.forEach { press(it.toString()) }

/**
 * How long to wait for a redraw. A key that changes nothing on screen waits all of it, and most of the time the tests
 * take is spent there. Too short and the screen is read before the key has taken hold, so it differs by platform.
 */
internal expect val redrawWait: Duration

/**
 * The screen once it matches [until]; fails with the last screen after a while. Generous, since creating a test
 * database on a loaded CI runner (Windows native especially) can take over ten seconds, and a pass returns at once.
 */
internal suspend fun TestMosaic<String>.screen(until: (String) -> Boolean = { true }): String {
    val deadline = TimeSource.Monotonic.markNow() + 30.seconds
    var last =
        try {
            awaitSnapshot(redrawWait)
        } catch (_: TimeoutCancellationException) {
            draw().render(AnsiLevel.NONE, false)
        }
    while (!until(last)) {
        check(deadline.hasNotPassedNow()) { "Timed out waiting for the screen. It shows:\n$last" }
        last =
            try {
                awaitSnapshot(redrawWait)
            } catch (_: TimeoutCancellationException) {
                last
            }
    }
    return last
}
