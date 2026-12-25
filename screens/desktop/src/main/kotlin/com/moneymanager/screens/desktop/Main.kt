package com.moneymanager.screens.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.moneymanager.browser.SystemBrowserLauncher
import com.moneymanager.computername.computersName
import com.moneymanager.core.cloud.CloseQuestion
import com.moneymanager.core.cloud.CloudAccount
import com.moneymanager.core.cloud.CloudDatabases
import com.moneymanager.core.cloud.CloudPasswordNeeded
import com.moneymanager.core.db.FileLedgerStore
import com.moneymanager.core.db.LedgerOpenException
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Fact
import com.moneymanager.core.session.Databases
import com.moneymanager.core.session.Startup
import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.readFile
import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.files.lastModifiedEpochMs
import com.moneymanager.files.readBytes
import com.moneymanager.localsettings.desktopLocalSettings
import com.moneymanager.pages.cloud.CloudPages
import com.moneymanager.pages.frame.ChangeRef
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.frame.Opening
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.deviceName
import com.moneymanager.pages.frame.opening
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.wizard.AppFolderPlaces
import com.moneymanager.pages.wizard.StartPages
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleOAuthDefaults
import com.moneymanager.remotestorage.googledrive.loopback.loopbackRemoteStorageProviderFactory
import com.moneymanager.screens.cloud.CloseDialog
import com.moneymanager.screens.cloud.CloudHeader
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.screens.frame.ErrorScreen
import com.moneymanager.screens.parts.AskDialog
import com.moneymanager.screens.parts.Leaving
import com.moneymanager.screens.parts.Loading
import com.moneymanager.screens.parts.LocalWriteLock
import com.moneymanager.screens.parts.MoneyTheme
import com.moneymanager.screens.wizard.StartScreen
import com.moneymanager.screens.wizard.WizardScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import java.awt.GraphicsEnvironment
import kotlin.time.Clock
import kotlin.time.Instant

private const val TITLE = "Money Manager 2"

/**
 * CSV files can be supplied at startup, with their account first. `--db <file>` before them opens, or
 * creates, that database rather than the one opened last.
 */
fun main(args: Array<String>) {
    val named = args.getOrNull(1).takeIf { args.firstOrNull() == "--db" }
    val imports = if (named == null) args.toList() else args.drop(2)
    try {
        runBlocking { run(named, imports, this) }
    } catch (failure: LedgerOpenException) {
        couldNotStart(checkNotNull(failure.message))
    } catch (expected: Exception) {
        couldNotStart(expected.message ?: "Something went wrong.", expected.stackTraceToString())
    }
}

private suspend fun run(
    named: String?,
    imports: List<String>,
    scope: CoroutineScope,
) {
    val files =
        imports
            .drop(1)
            .map { name ->
                val path = Path(name)
                val account = AccountRecord(listOf(Fact(imports.first())), emptyList())
                val source = SourceFile(path.name, readBytes(path), account)
                when (val reading = readFile(source, Instant.fromEpochMilliseconds(lastModifiedEpochMs(path)))) {
                    is FileReading.Read -> reading.file
                    FileReading.NotRecognised -> error("No strategy reads $name")
                    is FileReading.CannotRead -> error(reading.reason)
                    is FileReading.Several -> error("$name fits ${reading.strategies.joinToString()}")
                }
            }.distinctBy { it.batch.source }
    val settings = desktopLocalSettings
    val memory = DeviceMemory(settings)
    val vault = CredentialVaultImpl(FileVaultStorage(), ::vaultPathBesideDatabaseFile, settings)
    vault.bindToDatabase(defaultDatabaseFile().toString())
    val store = FileLedgerStore()
    val providers = loopbackRemoteStorageProviderFactory(vault, SystemBrowserLauncher())
    val cloud =
        CloudDatabases(
            store,
            settings,
            providers,
            { memory.deviceName(computersName()) },
        )
    val databases = Databases(store, settings, cloud)
    val account = CloudAccount(GOOGLE_DRIVE_PROVIDER_ID).takeIf { GoogleOAuthDefaults.isConfigured }
    val leaving = Leaving()
    val app = App(memory, cloud, vault, account, providers, scope, databases, leaving::settle)

    // What can be opened without asking is opened before the window; anything else is chosen in it.
    var gone: String? = null
    val startup = databases.startup(named)
    try {
        when (startup) {
            is Startup.Open -> {
                val _ = databases.open(startup.location)
            }

            is Startup.Create -> {
                val _ = databases.create(startup.location)
            }

            is Startup.Choose -> {
                gone = startup.gone
            }
        }
    } catch (_: CloudPasswordNeeded) {
        // It was removed from this device, and is taken from the cloud again like any other.
        gone = (startup as? Startup.Open)?.location
    }
    try {
        if (files.isNotEmpty()) {
            val ledger = checkNotNull(databases.current.value) { "Files are added to a database that is open. Name one with --db." }
            ledger.database.applyRequest(ImportRequest(files, ChangeStamp(Clock.System.now(), app.device()))).requireSaved()
        }
        val start = StartPages(databases, cloud, AppFolderPlaces, account, gone)
        val cloudPages = CloudPages(databases, cloud, memory, scope, leaving::settle)
        application(exitProcessOnExit = false) { MainWindow(app, databases, start, cloudPages, leaving) }
    } finally {
        // The save queues wait for more for as long as they are let, which would keep the app running without a window.
        scope.coroutineContext.job.children
            .toList()
            .forEach { it.cancelAndJoin() }
        databases.close()
    }
}

/** The one window: choosing a database, the wizard, or the app, and the question before it closes. */
@Composable
private fun ApplicationScope.MainWindow(
    app: App,
    databases: Databases,
    start: StartPages,
    cloudPages: CloudPages,
    leaving: Leaving,
) {
    val ledger by databases.current.collectAsState()
    val session by produceState<Session?>(null, ledger) { value = ledger?.let { session(app, it) } }
    var closing by remember { mutableStateOf<CloseQuestion?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var closed by remember { mutableStateOf(false) }
    var everOpened by remember { mutableStateOf(ledger != null) }
    if (ledger != null) everOpened = true
    val scope = rememberCoroutineScope()
    Window(
        onCloseRequest = {
            scope.launch {
                // First, as a save that is waited for is one more change that the cloud hasn't.
                if (!leaving.settle()) return@launch
                val question = if (ledger == null) null else cloudPages.closeQuestion()
                if (question == null) exitApplication() else closing = question
            }
        },
        title = ledger?.let { "$TITLE: ${Path(it.location).name}" } ?: TITLE,
        state = rememberWindowState(width = 1000.dp, height = 700.dp),
    ) {
        val open = session?.takeIf { it.ledger === ledger }
        leaving.queues = session?.saves
        when {
            closed -> {
                Plain(app) { Loading(what = "Closing") }
                problem?.let { says ->
                    Plain(app) {
                        AskDialog(
                            "Closed",
                            listOf(says),
                            PageAction("Close") { exitApplication() },
                            PageAction("Exit") { exitApplication() },
                        )
                    }
                }
            }

            !everOpened -> {
                Plain(app) {
                    StartScreen(start, app.vault, { chooseDatabase(save = false) }, { chooseDatabase(save = true) })
                }
            }

            open == null -> {
                Plain(app) { Loading(what = "Opening") }
            }

            else -> {
                OpenDatabase(open, cloudPages)
            }
        }
        Plain(app, filled = false) { leaving.Question() }
        closing?.let { question ->
            Plain(app, filled = false) {
                CloseDialog(cloudPages, question, onCancel = { closing = null }) { says ->
                    closing = null
                    if (says == null) {
                        exitApplication()
                    } else {
                        problem = says
                        closed = true
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenDatabase(
    session: Session,
    cloudPages: CloudPages,
) {
    var wizard by remember(session) { mutableStateOf(session.needsWizard) }
    var opensWith by remember(session) { mutableStateOf(openingPlace(session)) }
    val lock by session.ledger.writeLocks.collectAsState()
    CompositionLocalProvider(LocalWriteLock provides lock) {
        if (wizard) {
            Plain(session.app) {
                WizardScreen(session.wizard, session.wizardContent) {
                    opensWith = Place.FIRST
                    wizard = false
                }
            }
        } else {
            val screens = remember(session) { session.screens { wizard = true } }
            AppFrame(
                screens,
                opensWith,
                session.app.appearance,
                people = session.people,
                rememberedPeople = session.rememberedPeople,
                onPeople = session::rememberPeople,
                changes = session.changes,
                tasks = session.tasks,
                leadsTo = { task -> session.changeOf(task)?.let(::ChangeRef) },
                header = { CloudHeader(cloudPages, session.app.vault) },
                onOpen = session::opened,
                drops = { show ->
                    fileDrops { files ->
                        session.add(files)
                        show(ReportRef)
                    }
                },
            )
        }
    }
}

private fun openingPlace(session: Session): Place {
    val opening = opening(hasDatabase = true, isSetUp = true, session.app.memory)
    return (opening as? Opening.At)?.place ?: Place.FIRST
}

@Composable
private fun Plain(
    app: App,
    filled: Boolean = true,
    content: @Composable () -> Unit,
) {
    MoneyTheme(app.appearance) {
        if (filled) Surface(Modifier.fillMaxSize()) { content() } else content()
    }
}

/** Says why the app can't start, instead of only printing it: a person who started it from an icon sees no output. */
private fun couldNotStart(
    message: String,
    details: String? = null,
) {
    System.err.println(details ?: message)
    if (GraphicsEnvironment.isHeadless()) return
    application(exitProcessOnExit = false) {
        Window(onCloseRequest = ::exitApplication, title = TITLE) { ErrorScreen(message, details) }
    }
}
