package com.moneymanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.core.Opening
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.opening
import com.moneymanager.presenter.imports.rulesReport
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.session.REVIEW_RULES
import com.moneymanager.session.RulesReview
import com.moneymanager.tasks.isRunning
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.LocalVaultChooser
import com.moneymanager.ui.components.LocalWriteLock
import com.moneymanager.ui.components.MoneyTheme
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberCopy
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.LocalReadDispatcher
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.foundation.RequiredPlace
import com.moneymanager.ui.foundation.readPage
import com.moneymanager.ui.screens.cloud.CloudHeader
import com.moneymanager.ui.screens.importdirectory.ReportDetails
import com.moneymanager.ui.screens.wizard.StartScreen
import com.moneymanager.ui.screens.wizard.WizardScreen
import kotlinx.datetime.todayIn

/**
 * What the app shows: choosing a database, the wizard, or the places, and the question about what is being saved.
 *
 * [outside] is what the front end adds to the places of an open database, such as taking files that are dropped on it.
 * It is told how to show a page. [onReady] runs once when the chooser or open database is ready to show.
 * [onStartupStatus] reports the steps between opening a ledger and showing its first screen.
 */
@Composable
fun AppContent(
    app: App,
    start: StartPages,
    onReady: (() -> Unit)? = null,
    onStartupStatus: ((String) -> Unit)? = null,
    outside: @Composable (Session, show: (PageRef) -> Unit) -> Modifier = { _, _ -> Modifier },
) {
    // The person's own size of text, on top of the device's.
    val density = LocalDensity.current
    val sized = Density(density.density, density.fontScale * app.textSize.factor)
    CompositionLocalProvider(LocalDensity provides sized) { Content(app, start, onReady, onStartupStatus, outside) }
}

@Composable
private fun Content(
    app: App,
    start: StartPages,
    onReady: (() -> Unit)?,
    onStartupStatus: ((String) -> Unit)?,
    outside: @Composable (Session, show: (PageRef) -> Unit) -> Modifier,
) {
    val ledger by app.databases.current.collectAsState()
    val reportStatus by rememberUpdatedState(onStartupStatus)
    val session by produceState<Session?>(null, ledger) {
        value =
            ledger?.let {
                reportStatus?.invoke("Preparing the database session…")
                val open = session(app, it)
                reportStatus?.invoke("Displaying the first screen…")
                open
            }
    }
    var everOpened by remember { mutableStateOf(ledger != null) }
    if (ledger != null) everOpened = true
    val files = app.platform.files()
    val open = session?.takeIf { it.ledger === ledger }
    app.leaving.queues = session?.saves
    app.leaving.hasPendingReviews = { open?.hasPendingReviews() == true }
    CompositionLocalProvider(LocalVaultChooser provides files.chooseVault) {
        when {
            !everOpened -> {
                Plain(app) {
                    StartScreen(
                        start,
                        app.vault,
                        { files.chooseFile?.invoke() },
                        files.chooseNew?.let { choose -> { choose(NEW_DATABASE_FILE) } },
                    )
                }
            }

            open == null -> {
                Plain(app) { Loading(what = "Opening") }
            }

            else -> {
                key(open) {
                    CompositionLocalProvider(LocalReadDispatcher provides open.ledger.dispatcher) {
                        OpenDatabase(open, outside)
                    }
                }
            }
        }
    }
    Plain(app, filled = false) { app.leaving.Question() }
    if (onReady != null) {
        val ready = !everOpened || open != null
        val notifyReady by rememberUpdatedState(onReady)
        var notified by remember { mutableStateOf(false) }
        LaunchedEffect(ready) {
            if (ready && !notified) {
                withFrameNanos { }
                notified = true
                notifyReady()
            }
        }
    }
}

private const val NEW_DATABASE_FILE = "money.db"

@Composable
private fun OpenDatabase(
    session: Session,
    outside: @Composable (Session, show: (PageRef) -> Unit) -> Modifier,
) {
    val app = session.app
    var wizard by remember(session) { mutableStateOf(session.needsWizard) }
    var opensWith by remember(session) { mutableStateOf(openingPlace(session)) }
    val lock by session.ledger.writeLocks.collectAsState()
    val pending by app.databases.rulesReview.collectAsState()
    val review = pending?.takeIf { it.ledger === session.ledger }
    LaunchedEffect(session) { session.showRulesCheck() }
    val tasks by session.tasks.tasks.collectAsState()
    val accepting = tasks.isRunning(ACCEPT_RULES_TASK)
    val required =
        review?.let {
            RequiredPlace(Place.TO_DO) {
                key(review) {
                    RulesReport(review, session.ledger.externalWriteLock, accepting, session::acceptRules)
                }
            }
        }
    val writeNotice: @Composable () -> Unit = {
        lock?.takeIf { it != REVIEW_RULES && session.ledger.externalWriteLock == null }?.let { Words(it) }
    }
    val copy = rememberCopy()

    val files = app.platform.files()
    CompositionLocalProvider(LocalWriteLock provides lock) {
        if (wizard && review == null) {
            Plain(app) {
                Column {
                    writeNotice()
                    WizardScreen(session.wizard, session.wizardContent) {
                        opensWith = Place.FIRST
                        wizard = false
                    }
                }
            }
        } else {
            val screens = remember(session) { session.screens({ wizard = true }, copy, files) }
            AppFrame(
                screens,
                opensWith,
                app.appearance,
                people = session.people,
                rememberedPeople = session.rememberedPeople,
                onPeople = session::rememberPeople,
                changes = session.changes,
                tasks = session.tasks,
                leadsTo = { task -> session.changeOf(task)?.let(::ChangeRef) },
                header = {
                    if (required == null) {
                        writeNotice()
                        CloudHeader(app.cloudPages, app.vault)
                    }
                },
                onOpen = session::opened,
                drops = { show -> outside(session, show) },
                required = required,
                queueEdit = session.queueEdit,
                readDay = {
                    app.graph.params.clock
                        .todayIn(app.graph.params.zone)
                        .toString()
                },
            )
        }
    }
}

@Composable
private fun RulesReport(
    review: RulesReview,
    blocked: String?,
    accepting: Boolean,
    apply: (RulesReview) -> Unit,
) {
    val view by readPage(review, blocked) {
        review.rulesReport(blocked, accept = { apply(review) }, dismiss = {})
    }
    PageColumn {
        ReadContent(view) { report ->
            val confirm = report.confirm?.let { it.copy(enabled = it.enabled && blocked == null && !accepting) }
            ReportDetails(report.copy(confirm = confirm), showDismiss = false)
        }
    }
}

private fun openingPlace(session: Session): Place {
    val opening = opening(hasDatabase = true, isSetUp = true, session.app.memory)
    return (opening as? Opening.At)?.place ?: Place.FIRST
}

/** A screen of the app's look that isn't in the frame of the places. */
@Composable
fun Plain(
    app: App,
    filled: Boolean = true,
    content: @Composable () -> Unit,
) {
    MoneyTheme(app.appearance) {
        if (filled) Surface(Modifier.fillMaxSize()) { content() } else content()
    }
}
