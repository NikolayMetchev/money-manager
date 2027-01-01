package com.moneymanager.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.Ledger
import com.moneymanager.di.AppGraph
import com.moneymanager.di.DatabaseGraph
import com.moneymanager.di.createAppGraph
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.presenter.core.APPEARANCE
import com.moneymanager.presenter.core.LAST_PLACE
import com.moneymanager.presenter.core.OWNER_FILTER
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TEXT_SIZE
import com.moneymanager.presenter.history.HISTORY_FILTER
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.SOURCE_FILTER
import com.moneymanager.remotestorage.sync.CloudState
import com.moneymanager.session.RulesReview
import com.moneymanager.tasks.TaskManager
import com.moneymanager.ui.audit.HistoryScreens
import com.moneymanager.ui.components.Leaving
import com.moneymanager.ui.foundation.Screens
import com.moneymanager.ui.screens.accounts.AccountsScreens
import com.moneymanager.ui.screens.database.DatabaseOutside
import com.moneymanager.ui.screens.database.DatabaseScreens
import com.moneymanager.ui.screens.importdirectory.SourceScreens
import com.moneymanager.ui.screens.overview.OverviewScreens
import com.moneymanager.ui.screens.payslips.PayScreens
import com.moneymanager.ui.screens.reconciliation.ChecksScreens
import com.moneymanager.ui.screens.search.SearchScreens
import com.moneymanager.ui.screens.settings.SetupOutside
import com.moneymanager.ui.screens.settings.SetupScreens
import com.moneymanager.ui.screens.spending.SpendingScreens
import com.moneymanager.ui.screens.strategy.StrategyScreens
import com.moneymanager.ui.screens.todo.ToDoScreens
import com.moneymanager.ui.screens.transactions.TransactionScreens
import com.moneymanager.ui.screens.why.EntityEvidence
import com.moneymanager.ui.screens.why.WhyScreens
import com.moneymanager.ui.screens.wizard.WizardContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZoneContext

/** What the app is, whichever database is open. */
class App(
    internal val platform: Platform,
    params: (beforeReplacing: suspend () -> Boolean) -> AppParams,
) {
    /** Waits for what is being saved, and asks what to do if that goes wrong. */
    val leaving = Leaving()

    internal val graph: AppGraph = createAppGraph(params(leaving::settle))

    /** Outlives the pages. */
    internal val scope: CoroutineScope = graph.params.scope
    internal val vault = graph.vault
    internal val providers = graph.providers
    internal val account = graph.params.account
    internal val memory = graph.memory
    internal val cloud = graph.cloud
    val databases = graph.databases
    val cloudPages = graph.cloudPages

    internal val backup = graph.backup.also { scope.launch(ioDispatcher) { it.keepUp() } }

    /** Waits for what is being saved. False when the person wants to stay. */
    internal val settle: suspend () -> Boolean = leaving::settle

    var appearance by mutableStateOf(memory.device[APPEARANCE])
        internal set

    var textSize by mutableStateOf(memory.device[TEXT_SIZE])
        internal set

    val device get() = graph.device

    /** The time and device of a change made now. */
    val stamp get() = graph.stamp

    /** Takes the credentials file that goes with the database at [location]. */
    fun bindVault(location: String) = vault.bindToDatabase(location)

    /** How the open database and its copy in the cloud stand, again whenever that changes. */
    fun status(): Flow<CloudState?> = cloud.status(databases)
}

internal const val ACCEPT_RULES_TASK = "accept rules"

/** The pages of one open database. */
class Session internal constructor(
    val app: App,
    val ledger: Ledger,
) {
    /** Whether the wizard has to come first. */
    var needsWizard = false
        private set

    private val pages: DatabaseGraph =
        app.graph.createDatabaseGraph(
            DatabaseParams(
                ledger,
                app.scope,
                leaveProblem = ::leaveProblem,
                beforeReplacing = app.settle,
                openingSplash = app.platform.openingSplash,
                onTextSize = { app.textSize = it },
                onAppearance = { app.appearance = it },
            ),
        )
    private val remembered = pages.memory
    val tasks: TaskManager get() = pages.params.tasks

    /** Every save that nobody waits for, which closing waits for. */
    val saves get() = pages.params.saves

    private val evidence = EntityEvidence(pages.why)

    internal val people = pages.people::people

    init {
        app.scope.launch(ioDispatcher) { pages.ownCheck.runAtStartup() }
    }

    /** Sees whether the wizard has to come first, which is not where the copy in the cloud is ahead of this one. */
    internal suspend fun lookForWizard() {
        val locked = app.cloud.binding(ledger.location)?.behind == true
        needsWizard = !pages.statusQueries.status().setUp && !locked
    }

    /** Shows the check of the matching rules among the tasks, once it has something to say. */
    internal suspend fun showRulesCheck() {
        val progress = app.databases.rulesProgress
        progress.first { it != null }
        val _ =
            tasks.start("check rules", "Checking the matching rules", "Starting") {
                progress.takeWhile { it != null }.collect { it?.let(::report) }
                if (app.databases.rulesReview.value
                        ?.ledger === ledger
                ) {
                    "There is a report to review in To do"
                } else {
                    "Checked"
                }
            }
    }

    internal fun acceptRules(review: RulesReview) {
        val _ =
            tasks.start(ACCEPT_RULES_TASK, "Applying the matching rules", "Saving") {
                app.databases.acceptRules(review)
                "Saved"
            }
    }

    private suspend fun leaveProblem(): String? =
        when {
            tasks.tasks.value.any { it.isRunning } -> "Wait for what is running to finish, or stop it"
            hasPendingReviews() -> "Review pending changes in To do before switching databases"
            !app.settle() -> "Something is still being saved"
            else -> null
        }

    /** Reads files that a person dropped on the app, or shared with it, for a report of what adding them would do. */
    fun add(files: List<SourceFile>) = pages.runs.addFiles(files)

    internal val changes: Flow<String> = ledger.marks()
    internal val rememberedPeople get() = remembered[OWNER_FILTER]

    internal val queueEdit = pages.runs.reviews::prepareEdit

    internal fun hasPendingReviews(): Boolean =
        pages.runs.reviews.entries.value
            .any { !it.value.applied }

    fun pendingReviews(): Flow<Boolean> =
        pages.runs.reviews.entries
            .map { all -> all.any { !it.value.applied } }

    internal fun changeOf(task: Long): Long? = pages.runs.changeOf(task)

    internal fun rememberPeople(chosen: Set<Long>) {
        remembered[OWNER_FILTER] = chosen
    }

    internal fun opened(place: Place) {
        app.memory.device[LAST_PLACE] = place
    }

    internal val wizard get() = pages.wizard

    internal val wizardContent =
        WizardContent(
            pages.catalogue,
            pages.setupPages.places,
            pages.sources,
            app.vault,
            currency = app.platform.currency,
            timeZone = TimeZoneContext.System.currentTimeZone().id,
            folders = app.platform.diskFolders,
            connections = pages.setupPages.connections.takeIf { app.platform.wizardConnections },
            sharing = pages.sharing,
        )

    /**
     * The places, as the frame shows them. [runWizard] starts the wizard again, [copy] puts text on the clipboard and
     * [files] are the device's file dialogs.
     */
    internal fun screens(
        runWizard: () -> Unit,
        copy: (String) -> Unit,
        files: DatabaseOutside,
    ): List<Screens> {
        val toDo = ToDoScreens(pages.toDo, pages.toDoSaves, pages.runs)
        val transactions = TransactionScreens(pages.payments)
        val pay = PayScreens(pages.pay, pages.why)
        val history =
            HistoryScreens(pages.history, pages.changes, app.scope, remembered[HISTORY_FILTER]) {
                remembered[HISTORY_FILTER] = it
            }
        return listOf(
            OverviewScreens(pages.overview, pages.runs, app.platform.diskFolders),
            transactions,
            WhyScreens(pages.why, pay.extras(toDo.extras(transactions))),
            SearchScreens(pages.search),
            AccountsScreens(pages.accounts, evidence, pages.runs, pay),
            ChecksScreens(pages.checks, pages.ownCheck),
            pay,
            StrategyScreens(
                pages.editor,
                app.scope,
                readAgain = { keys ->
                    pages.runs.readAgain(keys)
                    open(ReportRef)
                },
            ) { source, name ->
                pages.runs.readAs(source, name)
                replace(ReportRef)
            },
            SpendingScreens(pages.spending, pages.payments, remembered),
            SourceScreens(pages.sources, pages.runs, app.vault, app.platform.diskFolders, remembered[SOURCE_FILTER]) {
                remembered[SOURCE_FILTER] = it
            },
            toDo,
            history,
            SetupScreens(
                pages.setupPages,
                evidence,
                runWizard,
                SetupOutside(
                    download = { pages.runs.download(connections = setOf(it)) },
                    review = pages.runs::review,
                    copy = copy,
                    diskFolders = app.platform.diskFolders,
                ),
                app.vault.state,
                pages.runs,
            ),
            DatabaseScreens(pages.databasePages, pages.databases, pages.credentials, files),
        )
    }
}

internal suspend fun session(
    app: App,
    ledger: Ledger,
): Session {
    app.vault.bindToDatabase(ledger.location)
    return Session(app, ledger).also { it.lookForWizard() }
}
