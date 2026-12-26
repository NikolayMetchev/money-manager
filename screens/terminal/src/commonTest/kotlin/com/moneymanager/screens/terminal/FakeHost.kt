package com.moneymanager.screens.terminal

import com.jakewharton.mosaic.terminal.AnsiLevel
import com.jakewharton.mosaic.terminal.KeyboardEvent
import com.jakewharton.mosaic.terminal.Terminal
import com.jakewharton.mosaic.testing.TestMosaic
import com.jakewharton.mosaic.testing.runMosaicTest
import com.moneymanager.core.cloud.CloudDatabases
import com.moneymanager.core.engine.finishSetup
import com.moneymanager.core.session.Databases
import com.moneymanager.core.strategy.Catalogue
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.credentialvault.UnlockRequest
import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.frame.LAST_PLACE
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.sources.FolderSources
import com.moneymanager.pages.wizard.AppFolderPlaces
import com.moneymanager.test.core.cloud.InMemoryCloud
import com.moneymanager.test.core.db.TEST_DEVICE
import com.moneymanager.test.core.db.TestLedgers
import com.moneymanager.test.core.db.testLedgers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
) : TerminalHost {
    private val store = (startup ?: testLedgers()).store
    private val settings = InMemoryLocalSettings().also { DeviceMemory(it).device[LAST_PLACE] = startsAt }
    val vault = inMemoryCredentialVault()
    val closed = mutableListOf<String>()

    override suspend fun withDatabase(
        location: String?,
        prompter: DialogPrompter,
        use: suspend (OpenDatabase) -> Unit,
    ): String? =
        coroutineScope {
            val cloud = CloudDatabases(store, settings, InMemoryCloud(), { TEST_DEVICE.name })
            val databases = Databases(store, settings, cloud)
            val wanted = location ?: checkNotNull(startup) { "No database to open" }.location
            val opened = if (store.exists(wanted)) databases.open(wanted) else databases.create(wanted)
            vault.bindToDatabase(opened.location)
            if (setUp) opened.database.finishSetup()
            val unlocking =
                launch {
                    vault.unlockRequest.filterNotNull().collect { request: UnlockRequest ->
                        val password = prompter.secret(request.reason)
                        if (password == null) vault.cancelUnlockRequest() else vault.unlock(password)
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
                        account = null,
                        providers = InMemoryCloud(),
                        catalogue = { Catalogue(HttpTransport { error("No server in this test") }) },
                        places = AppFolderPlaces,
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

/** Runs the terminal on [startup] in a screen wide enough for a whole test database path. */
internal fun terminal(
    startup: TestLedgers?,
    setUp: Boolean = true,
    startsAt: Place = Place.ACCOUNTS,
    test: suspend TestMosaic<String>.(FakeHost, TerminalController) -> Unit,
) = runBlocking {
    val scope = this
    val host = FakeHost(startup, setUp = setUp, startsAt = startsAt)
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
 * The screen once it matches [until]; fails with the last screen after a while. Generous, since creating a test
 * database on a loaded CI runner (Windows native especially) can take over ten seconds, and a pass returns at once.
 */
internal suspend fun TestMosaic<String>.screen(until: (String) -> Boolean = { true }): String {
    val deadline = TimeSource.Monotonic.markNow() + 30.seconds
    var last =
        try {
            awaitSnapshot(200.milliseconds)
        } catch (_: TimeoutCancellationException) {
            draw().render(AnsiLevel.NONE, false)
        }
    while (!until(last)) {
        check(deadline.hasNotPassedNow()) { "Timed out waiting for the screen. It shows:\n$last" }
        last =
            try {
                awaitSnapshot(200.milliseconds)
            } catch (_: TimeoutCancellationException) {
                last
            }
    }
    return last
}
