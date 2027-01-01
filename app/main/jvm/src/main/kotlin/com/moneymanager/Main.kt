package com.moneymanager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import co.touchlab.kermit.Logger
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.readFile
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerOpenException
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.files.absolutePath
import com.moneymanager.files.lastModifiedEpochMs
import com.moneymanager.files.readBytes
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.remotestorage.sync.CloseQuestion
import com.moneymanager.tasks.Steps
import com.moneymanager.ui.App
import com.moneymanager.ui.AppContent
import com.moneymanager.ui.Plain
import com.moneymanager.ui.components.AskDialog
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.foundation.ErrorScreen
import com.moneymanager.ui.foundation.LocalStartupTour
import com.moneymanager.ui.open
import com.moneymanager.ui.screens.cloud.CloseDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import java.awt.GraphicsEnvironment
import kotlin.time.Instant

internal const val TITLE = "Money Manager 2"

private val logger = Logger.withTag("Main")

/**
 * CSV files can be supplied at startup, with their account first. `--db <file>` before them opens, or
 * creates, that database rather than the one opened last.
 */
fun main(args: Array<String>) {
    installLogging()
    // On Linux, AWT's FileDialog uses an in-process GTK file chooser whose text rendering breaks when the JDK's bundled
    // libfreetype clashes with the system GTK's (blank labels, libfreetype errors). Fall back to AWT's own dialog. Must be
    // set before AWT initialises.
    if (System
            .getProperty("os.name")
            .orEmpty()
            .lowercase()
            .contains("linux")
    ) {
        System.setProperty("sun.awt.disableGtkFileDialogs", "true")
    }
    val named = args.getOrNull(1).takeIf { args.firstOrNull() == "--db" }
    val imports = if (named == null) args.toList() else args.drop(2)
    try {
        StartupSplash.show(TITLE).use { splash ->
            runBlocking { run(named, imports, this, splash) }
        }
    } catch (failure: LedgerOpenException) {
        couldNotStart(checkNotNull(failure.message))
    } catch (expected: Exception) {
        couldNotStart(expected.message ?: "Something went wrong.", expected.stackTraceToString())
    }
    endProcess()
}

private suspend fun run(
    named: String?,
    imports: List<String>,
    scope: CoroutineScope,
    splash: StartupSplash?,
) {
    val importPaths = imports.drop(1)
    if (importPaths.isNotEmpty()) splash?.showStatus("Reading import files…")
    val files =
        importPaths
            .map { name ->
                val path = Path(name)
                val account = AccountRecord(listOf(Fact(imports.first())), emptyList())
                val source = SourceFile(absolutePath(path).toString(), readBytes(path), account)
                when (val reading = readFile(source, Instant.fromEpochMilliseconds(lastModifiedEpochMs(path)))) {
                    is FileReading.Read -> reading.file
                    FileReading.NotRecognised -> error("No strategy reads $name")
                    is FileReading.CannotRead -> error(reading.reason)
                    is FileReading.Several -> error("$name fits ${reading.strategies.joinToString()}")
                }
            }.distinctBy { it.batch.source }
    val switching = DatabaseSwitchSplash()
    val app = desktopApp(scope, switching)
    // Open what we can while the splash is visible. Anything else is chosen in the main window.
    splash?.showStatus("Opening database…")
    val steps = Steps { splash?.showStatus(it.detail) }
    val start = withContext(steps) { app.open(named) }
    try {
        val ledger = app.databases.current.value
        if (ledger != null) {
            splash?.showStatus("Checking the matching rules…")
            coroutineScope {
                val progress =
                    splash?.let {
                        launch {
                            app.databases.rulesProgress
                                .filterNotNull()
                                .collect { splash.showStatus(it.detail) }
                        }
                    }
                try {
                    withContext(steps) { app.databases.finishRulesCheck(ledger) }
                } finally {
                    progress?.cancelAndJoin()
                }
            }
        }
        if (files.isNotEmpty()) {
            splash?.showStatus("Importing transactions…")
            checkNotNull(ledger) { "Files are added to a database that is open. Name one with --db." }
            withContext(steps) {
                ledger.database.applyRequest(ImportRequest(files, app.stamp)).requireSaved()
            }
        }
        // The installer's smoke test waits for this line.
        logger.i { "Money Manager started" }
        splash?.showStatus("Reading display settings…")
        val scale = displayScale()
        splash?.showStatus("Starting the main window…")
        application(exitProcessOnExit = false) {
            val current by app.databases.current.collectAsState()
            key(current) { MainWindow(app, start, current, scale, splash, switching) }
        }
        // Every save was waited for before the window closed, and what is left is atomic.
        endProcessIfStuck()
    } finally {
        // The save queues wait for more for as long as they are let, which would keep the app running without a window.
        // All are told to stop before any is waited for, so that a slow one doesn't let the others carry on.
        val running =
            scope.coroutineContext.job.children
                .toList()
        running.forEach { it.cancel() }
        running.joinAll()
        app.databases.close()
    }
}

/** The one window, and the question before it closes. */
@Composable
private fun ApplicationScope.MainWindow(
    app: App,
    start: StartPages,
    ledger: Ledger?,
    scale: Float,
    splash: StartupSplash?,
    switching: DatabaseSwitchSplash,
) {
    var closing by remember { mutableStateOf<CloseQuestion?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var closed by remember { mutableStateOf(false) }
    val probe = remember { DesktopStartupProbe.fromEnvironment(onDone = ::exitApplication) }
    val scope = rememberCoroutineScope()
    Window(
        visible = !switching.opening,
        onCloseRequest = {
            scope.launch {
                // First, as a save that is waited for is one more change that the cloud hasn't.
                if (!app.leaving.settle()) return@launch
                val question = if (ledger == null) null else app.cloudPages.closeQuestion()
                if (question == null) exitApplication() else closing = question
            }
        },
        title = ledger?.let { "$TITLE: ${Path(it.location).name}" } ?: TITLE,
        state = rememberWindowState(width = 1000.dp * scale, height = 700.dp * scale),
    ) {
        DisposableEffect(window) {
            switching.window = window
            onDispose { if (switching.window === window) switching.window = null }
        }
        Scaled(scale) {
            if (probe != null) {
                LaunchedEffect(probe) {
                    withFrameNanos { }
                    probe.reached("first-frame")
                }
            }
            if (closed) {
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
            } else {
                CompositionLocalProvider(LocalStartupTour provides probe?.tour) {
                    AppContent(
                        app,
                        start,
                        onReady = {
                            splash?.close()
                            switching.ready(ledger)
                        },
                        onStartupStatus = { message ->
                            splash?.showStatus(message)
                            switching.showStatus(message)
                        },
                    ) { session, show ->
                        fileDrops { files ->
                            session.add(files)
                            show(ReportRef)
                        }
                    }
                }
            }
            closing?.let { question ->
                Plain(app, filled = false) {
                    CloseDialog(app.cloudPages, question, onCancel = { closing = null }) { says ->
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
}

/** Says why the app can't start, instead of only printing it: a person who started it from an icon sees no output. */
private fun couldNotStart(
    message: String,
    details: String? = null,
) {
    logger.e { "Could not start: ${details ?: message}" }
    if (GraphicsEnvironment.isHeadless()) return
    val scale = displayScale()
    application(exitProcessOnExit = false) {
        Window(onCloseRequest = ::exitApplication, title = TITLE) { Scaled(scale) { ErrorScreen(message, details) } }
    }
}
