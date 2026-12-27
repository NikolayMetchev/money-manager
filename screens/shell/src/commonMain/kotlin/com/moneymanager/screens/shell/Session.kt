package com.moneymanager.screens.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.core.cloud.CloudAccount
import com.moneymanager.core.cloud.CloudDatabases
import com.moneymanager.core.cloud.CloudState
import com.moneymanager.core.cloud.CredentialBackup
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.LedgerStore
import com.moneymanager.core.db.ownCheck
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Device
import com.moneymanager.core.queries.StatusQueries
import com.moneymanager.core.session.Databases
import com.moneymanager.core.strategy.Catalogue
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.checks.OwnCheck
import com.moneymanager.pages.cloud.CloudPages
import com.moneymanager.pages.database.CredentialsPages
import com.moneymanager.pages.database.DatabasePages
import com.moneymanager.pages.database.DatabasesPages
import com.moneymanager.pages.database.DeviceRows
import com.moneymanager.pages.database.rememberCheck
import com.moneymanager.pages.frame.APPEARANCE
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.frame.LAST_PLACE
import com.moneymanager.pages.frame.OWNER_FILTER
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.TEXT_SIZE
import com.moneymanager.pages.frame.deviceName
import com.moneymanager.pages.frame.installation
import com.moneymanager.pages.history.ChangePages
import com.moneymanager.pages.history.HISTORY_FILTER
import com.moneymanager.pages.history.HistoryPages
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.pages.overview.OverviewPages
import com.moneymanager.pages.parts.SaveQueues
import com.moneymanager.pages.pay.PayPages
import com.moneymanager.pages.search.SearchPages
import com.moneymanager.pages.setup.CataloguePages
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.pages.setup.SharingPages
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.SOURCE_FILTER
import com.moneymanager.pages.spending.SpendingPages
import com.moneymanager.pages.strategy.EditorPages
import com.moneymanager.pages.todo.ToDoPages
import com.moneymanager.pages.todo.ToDoSaves
import com.moneymanager.pages.transactions.TransactionPages
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.pages.wizard.StartPages
import com.moneymanager.pages.wizard.WizardPages
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.screens.accounts.AccountsScreens
import com.moneymanager.screens.checks.ChecksScreens
import com.moneymanager.screens.database.DatabaseOutside
import com.moneymanager.screens.database.DatabaseScreens
import com.moneymanager.screens.frame.Screens
import com.moneymanager.screens.history.HistoryScreens
import com.moneymanager.screens.overview.OverviewScreens
import com.moneymanager.screens.parts.Leaving
import com.moneymanager.screens.pay.PayScreens
import com.moneymanager.screens.search.SearchScreens
import com.moneymanager.screens.setup.SetupOutside
import com.moneymanager.screens.setup.SetupScreens
import com.moneymanager.screens.sources.SourceScreens
import com.moneymanager.screens.spending.SpendingScreens
import com.moneymanager.screens.strategy.StrategyScreens
import com.moneymanager.screens.todo.ToDoScreens
import com.moneymanager.screens.transactions.TransactionScreens
import com.moneymanager.screens.why.EntityEvidence
import com.moneymanager.screens.why.WhyScreens
import com.moneymanager.screens.wizard.WizardContent
import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** What the app is, whichever database is open. */
class App(
    internal val platform: Platform,
    settings: LocalSettings,
    store: LedgerStore,
    internal val vault: CredentialVault,
    internal val providers: RemoteStorageProviderFactory,
    /** The account that the app's own client signs in with. Null where it has none. */
    internal val account: CloudAccount?,
    /** Outlives the pages. */
    internal val scope: CoroutineScope,
) {
    internal val memory = DeviceMemory(settings)
    internal val cloud = CloudDatabases(store, settings, providers, { memory.deviceName(platform.deviceName) })
    val databases = Databases(store, settings, cloud)

    internal val backup = CredentialBackup(vault, providers, settings).also { scope.launch(ioDispatcher) { it.keepUp() } }

    /** Waits for what is being saved, and asks what to do if that goes wrong. */
    val leaving = Leaving()

    val cloudPages = CloudPages(databases, cloud, memory, scope, leaving::settle)

    /** Waits for what is being saved. False when the person wants to stay. */
    internal val settle: suspend () -> Boolean = leaving::settle

    var appearance by mutableStateOf(memory.device[APPEARANCE])
        internal set

    var textSize by mutableStateOf(memory.device[TEXT_SIZE])
        internal set

    val device: () -> Device = { Device(memory.installation(), memory.deviceName(platform.deviceName)) }

    /** How the open database and its copy in the cloud stand, again whenever that changes. */
    fun status(): Flow<CloudState?> = cloud.status(databases)
}

/** The pages of one open database. */
class Session internal constructor(
    val app: App,
    val ledger: Ledger,
    /** Whether the wizard has to come first. */
    val needsWizard: Boolean,
) {
    private val database = ledger.database
    private val stamp = { ChangeStamp(Clock.System.now(), app.device()) }
    private val today = { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    private val remembered = app.memory.database(ledger.location)
    val tasks = TaskManager(app.scope)
    private val ownCheck =
        OwnCheck(ran = { remembered.rememberCheck(today(), it) }) { ledger.ownCheck() }
            .also { check -> app.scope.launch(ioDispatcher) { check.run() } }

    /** Every save that nobody waits for, which closing waits for. */
    val saves = SaveQueues(app.scope)
    private val toDoPages = ToDoPages(ledger, today, stamp)
    private val toDoSaves = ToDoSaves(toDoPages, saves)
    private val transactionPages = TransactionPages(ledger, stamp, saves)
    private val spendingPages = SpendingPages(database, today, stamp, saves)
    private val sources = sources(ledger, app.vault, app.device, tasks, app.platform.folderSources(app.vault))
    private val why = WhyPages(ledger, stamp)
    private val evidence = EntityEvidence(why)
    private val catalogue = CataloguePages(ledger, app.device) { Catalogue() }
    private val sharing = SharingPages(database, remembered, app.account, app.providers)
    private val databasePages =
        DatabasePages(
            ledger,
            remembered,
            ownCheck,
            CloudPages(app.databases, app.cloud, app.memory, app.scope, app.settle),
            app.account,
            app.platform.ownAccount,
        )
    private val databasesPages =
        DatabasesPages(
            app.databases,
            app.cloud,
            StartPages(app.databases, app.cloud, app.platform.places, app.account),
            app.platform.places,
            app.scope,
            beforeLeaving = ::leaveProblem,
        )
    private val deviceRows = DeviceRows(ledger, databasePages, databasesPages, app.cloud, app.vault)
    private val setup =
        SetupPages(
            ledger,
            stamp,
            app.memory,
            app.platform.deviceName,
            catalogue,
            app.vault,
            sharing,
            deviceRows::row,
            onAppearance = { app.appearance = it },
            onTextSize = { app.textSize = it },
        )

    internal val people = LedgerPages(database)::people

    private suspend fun leaveProblem(): String? =
        when {
            tasks.tasks.value.any { it.isRunning } -> "Wait for what is running to finish, or stop it"
            !app.settle() -> "Something is still being saved"
            else -> null
        }

    /** Reads files that a person dropped on the app, or shared with it, for a report of what adding them would do. */
    fun add(files: List<SourceFile>) = sources.runs.addFiles(files)

    internal val changes: Flow<String> = ledger.marks()
    internal val rememberedPeople get() = remembered[OWNER_FILTER]

    internal fun changeOf(task: Long): Long? = sources.runs.changeOf(task)

    internal fun rememberPeople(chosen: Set<Long>) {
        remembered[OWNER_FILTER] = chosen
    }

    internal fun opened(place: Place) {
        app.memory.device[LAST_PLACE] = place
    }

    internal val wizard = WizardPages(ledger, app.cloud, app.account, app.memory, setup.places)

    internal val wizardContent =
        WizardContent(
            catalogue,
            setup.places,
            sources.pages,
            currency = app.platform.currency,
            timeZone = TimeZoneContext.System.currentTimeZone().id,
            folders = app.platform.diskFolders,
            connections = setup.connections.takeIf { app.platform.wizardConnections },
            sharing = sharing,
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
        val toDo = ToDoScreens(toDoPages, toDoSaves, sources.runs)
        val transactions = TransactionScreens(transactionPages)
        val why = WhyPages(ledger, stamp)
        val pay = PayScreens(PayPages(ledger, today, stamp), why)
        val history =
            HistoryScreens(HistoryPages(database), ChangePages(ledger, stamp), app.scope, remembered[HISTORY_FILTER]) {
                remembered[HISTORY_FILTER] = it
            }
        return listOf(
            OverviewScreens(OverviewPages(ledger, today, stamp), sources.runs, app.platform.diskFolders),
            transactions,
            WhyScreens(why, pay.extras(toDo.extras(transactions))),
            SearchScreens(SearchPages(database, AccountsPages(ledger, today, stamp))),
            AccountsScreens(AccountsPages(ledger, today, stamp), evidence, pay),
            ChecksScreens(ChecksPages(ledger, stamp), ownCheck),
            pay,
            StrategyScreens(
                EditorPages(ledger, stamp, app.vault, remembered),
                app.scope,
                readAgain = { keys ->
                    sources.runs.readAgain(keys)
                    open(ReportRef)
                },
            ) { source, name ->
                sources.runs.readAs(source, name)
                replace(ReportRef)
            },
            SpendingScreens(spendingPages, transactionPages, remembered),
            SourceScreens(sources.pages, sources.runs, app.vault, app.platform.diskFolders, remembered[SOURCE_FILTER]) {
                remembered[SOURCE_FILTER] = it
            },
            toDo,
            history,
            SetupScreens(
                setup,
                evidence,
                runWizard,
                SetupOutside(
                    download = { sources.runs.download(connections = setOf(it)) },
                    review = sources.runs::review,
                    copy = copy,
                    diskFolders = app.platform.diskFolders,
                ),
                app.vault.state,
            ),
            DatabaseScreens(
                databasePages,
                databasesPages,
                CredentialsPages(app.vault, app.backup, app.account ?: app.cloud.binding(ledger.location)?.account),
                files,
            ),
        )
    }
}

internal suspend fun session(
    app: App,
    ledger: Ledger,
): Session {
    app.vault.bindToDatabase(ledger.location)
    val locked = app.cloud.binding(ledger.location)?.behind == true
    return Session(app, ledger, needsWizard = !StatusQueries(ledger.database).status().setUp && !locked)
}
