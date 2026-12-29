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
import com.moneymanager.di.createAppGraph
import com.moneymanager.importer.finishSetup
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.LAST_PLACE
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.testLedgers
import com.moneymanager.test.di.TemporaryPlaces
import com.moneymanager.test.di.noDriveFolders
import com.moneymanager.test.di.testAppParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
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
    /** What opens folders, on the device and on Google Drive. */
    private val folders: FolderSources = noDriveFolders(),
) : TerminalHost {
    val store = (startup ?: testLedgers()).store
    private val settings = InMemoryLocalSettings().also { DeviceMemory(it).device[LAST_PLACE] = startsAt }
    val inCloud = InMemoryCloud()

    /** Where databases that the app makes go, so that none is made in the app's own folder. */
    val places = TemporaryPlaces()

    private val app =
        createAppGraph(
            testAppParams(
                CoroutineScope(SupervisorJob()),
                store,
                settings = settings,
                cloud = inCloud,
                account = account,
                places = places,
                published = published,
                deviceName = "This computer",
                clock = Clock.System,
                folders = folders,
            ),
        )
    val vault = app.vault
    val closed = mutableListOf<String>()

    override suspend fun withDatabase(
        location: String?,
        prompter: DialogPrompter,
        use: suspend (OpenDatabase) -> Unit,
    ): String? =
        coroutineScope {
            val wanted = location ?: checkNotNull(startup) { "No database to open" }.location
            val opened = if (store.exists(wanted)) app.databases.open(wanted) else app.databases.create(wanted)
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
                use(OpenDatabase(app) { })
            } finally {
                unlocking.cancel()
                closed += opened.location
                app.databases.close()
            }
            "Didn't upload".takeIf { opened.location == refuseClosing }
        }

    override fun suggested(): String? = null
}

/** Runs the terminal on [startup] in a screen wide enough for a whole test database path. */
internal fun terminal(
    startup: TestLedgers?,
    setUp: Boolean = true,
    startsAt: Place = Place.ACCOUNTS,
    account: CloudAccount? = null,
    published: HttpTransport? = null,
    folders: FolderSources = noDriveFolders(),
    test: suspend TestMosaic<String>.(FakeHost, TerminalController) -> Unit,
) = runBlocking {
    val scope = this
    val host =
        if (published == null) {
            FakeHost(startup, setUp = setUp, startsAt = startsAt, account = account, folders = folders)
        } else {
            FakeHost(startup, setUp = setUp, startsAt = startsAt, account = account, published = published, folders = folders)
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
    takeHold()
}

/** Sends [keys] before the screen redraws, as a fast typist or a paste does, so they all reach one composition. */
internal suspend fun TestMosaic<String>.pressTogether(vararg keys: String) {
    keys.forEach { sendKeyEvent(keyboardEvent(it)) }
    takeHold()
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
    takeHold()
}

internal suspend fun TestMosaic<String>.type(text: String) = text.forEach { press(it.toString()) }

/**
 * Draws until what was sent, or changed by hand, is on the screen. Waiting for one change isn't enough: a snapshot returns
 * at once for a change that was drawn before, so the screen read next is the old one, and a key then goes to what is no
 * longer there. A key is handled in one frame and composed in a later one, each after other work has had its turn.
 */
internal suspend fun TestMosaic<String>.takeHold() {
    repeat(FRAMES_TO_TAKE_HOLD) {
        delay(1.milliseconds)
        try {
            // Too short to wait for a change: it sends one frame.
            awaitSnapshot(1.milliseconds)
        } catch (_: TimeoutCancellationException) {
            // The frame changed nothing.
        }
    }
    screen()
}

private const val FRAMES_TO_TAKE_HOLD = 3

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
