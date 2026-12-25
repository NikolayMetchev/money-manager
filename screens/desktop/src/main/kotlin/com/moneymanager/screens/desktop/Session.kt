package com.moneymanager.screens.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.computername.computersName
import com.moneymanager.core.cloud.CloudAccount
import com.moneymanager.core.cloud.CloudDatabases
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.ownCheck
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Device
import com.moneymanager.core.queries.StatusQueries
import com.moneymanager.core.session.Databases
import com.moneymanager.core.strategy.Catalogue
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.credentialvault.CredentialVault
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
import com.moneymanager.pages.frame.Appearance
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.frame.LAST_PLACE
import com.moneymanager.pages.frame.OWNER_FILTER
import com.moneymanager.pages.frame.Place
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
import com.moneymanager.pages.wizard.AppFolderPlaces
import com.moneymanager.pages.wizard.StartPages
import com.moneymanager.pages.wizard.WizardPages
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleDriveCredentials
import com.moneymanager.screens.accounts.AccountsScreens
import com.moneymanager.screens.checks.ChecksScreens
import com.moneymanager.screens.database.DatabaseOutside
import com.moneymanager.screens.database.DatabaseScreens
import com.moneymanager.screens.frame.Screens
import com.moneymanager.screens.history.HistoryScreens
import com.moneymanager.screens.overview.OverviewScreens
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
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.Currency
import java.util.Locale
import kotlin.time.Clock

/** What the app is, whichever database is open. */
internal class App(
    val memory: DeviceMemory,
    val cloud: CloudDatabases,
    val vault: CredentialVault,
    val account: CloudAccount?,
    val providers: RemoteStorageProviderFactory,
    val scope: CoroutineScope,
    val databases: Databases,
    /** Waits for what is being saved. False when the person wants to stay. */
    val settle: suspend () -> Boolean,
) {
    var appearance: Appearance by mutableStateOf(memory.device[APPEARANCE])

    val device: () -> Device = { Device(memory.installation(), memory.deviceName(computersName())) }
}

/** The pages of one open database. */
internal class Session(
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
    private val sources = sources(ledger, app.vault, app.device, tasks)
    private val why = WhyPages(ledger, stamp)
    private val evidence = EntityEvidence(why)
    private val catalogue = CataloguePages(ledger, app.device) { Catalogue() }
    private val sharing = SharingPages(database, remembered, app.account, app.providers)
    private val databasePages =
        DatabasePages(ledger, remembered, ownCheck, CloudPages(app.databases, app.cloud, app.memory, app.scope, app.settle), app.account) {
            id,
            secret,
            ->
            CloudAccount(GOOGLE_DRIVE_PROVIDER_ID, GoogleDriveCredentials(id, secret).toConfig())
        }
    private val databasesPages =
        DatabasesPages(
            app.databases,
            app.cloud,
            StartPages(app.databases, app.cloud, AppFolderPlaces, app.account),
            AppFolderPlaces,
            app.scope,
            beforeLeaving = ::leaveProblem,
        )
    private val deviceRows = DeviceRows(ledger, databasePages, databasesPages, app.cloud, app.vault)
    private val setup =
        SetupPages(
            ledger,
            stamp,
            app.memory,
            computersName(),
            catalogue,
            app.vault,
            sharing,
            deviceRows::row,
        ) { app.appearance = it }

    private val setupOutside =
        SetupOutside(
            download = { sources.runs.download(connections = setOf(it)) },
            review = sources.runs::review,
            copy = { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(it), null) },
        )

    val people = LedgerPages(database)::people

    private suspend fun leaveProblem(): String? =
        when {
            tasks.tasks.value.any { it.isRunning } -> "Wait for what is running to finish, or stop it"
            !app.settle() -> "Something is still being saved"
            else -> null
        }

    /** Reads files that a person dropped on the window, for a report of what adding them would do. */
    fun add(files: List<SourceFile>) = sources.runs.addFiles(files)

    val changes: Flow<String> = ledger.marks()
    val rememberedPeople get() = remembered[OWNER_FILTER]

    fun changeOf(task: Long): Long? = sources.runs.changeOf(task)

    fun rememberPeople(chosen: Set<Long>) {
        remembered[OWNER_FILTER] = chosen
    }

    fun opened(place: Place) {
        app.memory.device[LAST_PLACE] = place
    }

    val wizard = WizardPages(ledger, app.cloud, app.account, app.memory, setup.places)

    val wizardContent =
        WizardContent(
            catalogue,
            setup.places,
            sources.pages,
            currency = runCatching { Currency.getInstance(Locale.getDefault()).currencyCode }.getOrNull(),
            timeZone = TimeZoneContext.System.currentTimeZone().id,
            connections = setup.connections,
            sharing = sharing,
        )

    /** The places, as the frame shows them. [runWizard] starts the wizard again. */
    fun screens(runWizard: () -> Unit): List<Screens> {
        val toDo = ToDoScreens(toDoPages, toDoSaves, sources.runs)
        val transactions = TransactionScreens(transactionPages)
        val why = WhyPages(ledger, stamp)
        val pay = PayScreens(PayPages(ledger, today, stamp), why)
        val history =
            HistoryScreens(HistoryPages(database), ChangePages(ledger, stamp), app.scope, remembered[HISTORY_FILTER]) {
                remembered[HISTORY_FILTER] = it
            }
        return listOf(
            OverviewScreens(OverviewPages(ledger, today, stamp), sources.runs),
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
            SourceScreens(sources.pages, sources.runs, app.vault, remembered = remembered[SOURCE_FILTER]) {
                remembered[SOURCE_FILTER] = it
            },
            toDo,
            history,
            SetupScreens(setup, evidence, runWizard, setupOutside, app.vault.state),
            DatabaseScreens(
                databasePages,
                databasesPages,
                CredentialsPages(app.vault),
                DatabaseOutside({ chooseDatabase(save = false) }, { chooseDatabase(save = true, suggested = it) }),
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
