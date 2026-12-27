package com.moneymanager.tui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.Ledger
import com.moneymanager.database.di.repositories
import com.moneymanager.database.ownCheck
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.core.LAST_PLACE
import com.moneymanager.presenter.core.Navigation
import com.moneymanager.presenter.core.OWNER_FILTER
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.database.CredentialsPages
import com.moneymanager.presenter.database.DatabasePages
import com.moneymanager.presenter.database.DatabasesPages
import com.moneymanager.presenter.database.DeviceRows
import com.moneymanager.presenter.database.rememberCheck
import com.moneymanager.presenter.history.ChangePages
import com.moneymanager.presenter.history.HISTORY_FILTER
import com.moneymanager.presenter.history.HistoryPages
import com.moneymanager.presenter.history.HistorySettings
import com.moneymanager.presenter.imports.Outside
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.ledger.LedgerPages
import com.moneymanager.presenter.overview.OverviewPages
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.setup.CataloguePages
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.setup.SharingPages
import com.moneymanager.presenter.spending.SpendingPages
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.presenter.transactions.AlreadyThere
import com.moneymanager.presenter.transactions.TransactionList
import com.moneymanager.presenter.transactions.TransactionListRef
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.presenter.wizard.WizardPages
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.TransactionFilter
import com.moneymanager.query.TransactionQueries
import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** The places that the terminal has, in tab order. */
internal val PLACES: List<Place> = Place.entries

/** What is shown: a place, or a page opened from one. */
internal sealed interface Shown {
    data class AtPlace(
        val place: Place,
    ) : Shown

    data class AtPage(
        val place: Place,
        val ref: PageRef,
    ) : Shown
}

/**
 * The pages of one open database, and where the person is in them. The database can be replaced by a download, so the
 * pages are made for the [Ledger] that is open when they are asked for.
 */
internal class Session(
    val opened: OpenDatabase,
    val tasks: TaskManager,
    private val scope: CoroutineScope,
    /** Closes this database and opens the one at a location, making it if it isn't there. */
    val switchDatabase: (String) -> Unit,
) {
    /** What the pages have running, which closing the database ends and waits for. */
    private val pageWork = SupervisorJob(scope.coroutineContext[Job])

    /** A scope for the pages' work, run in [context]. */
    fun work(context: CoroutineContext = scope.coroutineContext): CoroutineScope = CoroutineScope(context + pageWork)

    /** Every save that nobody waits for, which closing waits for. */
    val saves = SaveQueues(scope)

    /** The app's own check, which runs when a database is opened, and again when asked. */
    var ownCheckFound by mutableStateOf<Int?>(null)

    /** What waits to be agreed to, over every page. */
    var proposal: Proposal? by mutableStateOf(null)
    val proposalCursor = Cursor()

    val cursors = mutableMapOf<Any, Cursor>()

    fun cursor(key: Any): Cursor = cursors.getOrPut(key) { Cursor() }

    var navigation by mutableStateOf(Navigation<Shown>(Shown.AtPlace(opened.memory.device[LAST_PLACE])))

    val place: Place
        get() =
            when (val shown = navigation.current) {
                is Shown.AtPlace -> shown.place
                is Shown.AtPage -> shown.place
            }

    fun goTo(place: Place) {
        proposal = null
        opened.memory.device[LAST_PLACE] = place
        navigation = Navigation(Shown.AtPlace(place))
    }

    fun open(ref: PageRef) {
        navigation = navigation.open(Shown.AtPage(place, ref))
    }

    fun openAccount(
        account: Long,
        at: Long? = null,
    ) = open(AccountRef(account, at))

    fun openTransaction(transaction: Long) = open(TransactionRef(transaction))

    fun back() {
        navigation = navigation.back()
    }

    /** The picker that is open over the page, which takes every key. */
    var picker: OpenPicker<*>? by mutableStateOf(null)

    fun <T> pick(
        title: String,
        items: List<Pair<T, String>>,
        chosen: Set<T>,
        single: Boolean = false,
        pinned: Int = 0,
        apply: (Set<T>) -> Unit,
    ) {
        picker = OpenPicker(MultiSelect(title, items, chosen, single, pinned), apply)
    }

    private var made: Pages? = null

    fun pages(ledger: Ledger): Pages = made?.takeIf { it.ledger === ledger } ?: Pages(this, ledger, scope).also { made = it }

    val accountsState = AccountsState()
    val accountPages = mutableMapOf<AccountRef, AccountPageState>()
    val transactionPages = mutableMapOf<Long, TransactionPageState>()
    val sourcePageCursors = mutableMapOf<Long, Cursor>()
    val transactionsState = TransactionsState()
    val sourcesState = SourcesState()
    val toDoState = ToDoState()
    val checksState = ChecksState()
    val payState = PayState()
    val spendingState = SpendingState()
    val setupState = SetupState()
    val catalogueState = CatalogueState()
    val appRenames = mutableIntStateOf(0)
    val databaseState = DatabaseState()
    val databasesState = DatabasesState()
    val historyState = HistoryState()
    val changePages = mutableMapOf<Long, ChangeState>()
    val setUpCursor = Cursor()
    val transactionLists = mutableMapOf<TransactionListRef, TransactionsState>()
    val paymentForms = mutableMapOf<PageRef, PaymentFormState>()
    val joinStates = mutableMapOf<JoinRef, JoinState>()

    /** Payments that the one being added may be. */
    var alreadyThere by mutableStateOf(emptyList<AlreadyThere>())
    val mergeStates = mutableMapOf<MergeRef, MergeState>()
    val ordersStates = mutableMapOf<OrdersRef, OrdersState>()
}

/** The page models of one database. */
internal class Pages(
    session: Session,
    val ledger: Ledger,
    scope: CoroutineScope,
) {
    private val opened = session.opened
    private val database = ledger.database
    private val stamp = { ChangeStamp(Clock.System.now(), opened.device()) }
    private val today: () -> LocalDate = { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    private val remembered = opened.memory.database(ledger.location)

    val accounts = AccountsPages(ledger, today, stamp)
    val transactions = TransactionList(TransactionQueries(database), ioDispatcher)
    val setup = SetupQueries(database)
    val assets = database.repositories.assets
    val why = WhyPages(ledger, stamp)
    val people = LedgerPages(database)
    val sources = SourcePages(database, opened.folders, opened.device)
    val runs =
        Runs(
            ledger,
            opened.device,
            session.tasks,
            Outside(opened.vault, opened.http) { device -> opened.scanner(ledger, device) },
        )

    val history = HistoryPages(database)
    val toDo = ToDoPages(ledger, today, stamp)
    val payments = TransactionPages(ledger, stamp, session.saves)
    val checks = ChecksPages(ledger, stamp)
    val pay = PayPages(ledger, today, stamp)
    val spending = SpendingPages(database, today, stamp, session.saves)
    val overview = OverviewPages(ledger, today, stamp)
    val ownCheck =
        OwnCheck(ran = { found ->
            remembered.rememberCheck(today(), found)
            session.ownCheckFound = found
        }) { ledger.ownCheck() }
    val catalogue = CataloguePages(ledger, opened.device) { opened.catalogue() }
    private val cloudPages = CloudPages(opened.databases, opened.cloud, opened.memory, scope) { true }
    private val start = StartPages(opened.databases, opened.cloud, opened.places, opened.account)
    val databases = DatabasesPages(opened.databases, opened.cloud, start, opened.places, scope)
    val databasePages = DatabasePages(ledger, remembered, ownCheck, cloudPages, opened.account)
    val credentials = CredentialsPages(opened.vault)
    private val deviceRows = DeviceRows(ledger, databasePages, databases, opened.cloud, opened.vault)
    val sharing = SharingPages(database, remembered, opened.account, opened.providers)
    val setupPages =
        SetupPages(
            ledger,
            stamp,
            opened.memory,
            opened.computersName,
            catalogue,
            opened.vault,
            sharing,
            deviceRows::row,
        )
    val wizard = WizardPages(ledger, opened.cloud, opened.account, opened.memory, setupPages.places)

    fun currentDay(): LocalDate = today()

    val changes = ChangePages(ledger, stamp)

    /** The filters of History, as chosen last on any front end. */
    var historySettings by mutableStateOf(remembered[HISTORY_FILTER])
        private set

    fun chooseHistory(chosen: HistorySettings) {
        remembered[HISTORY_FILTER] = chosen
        historySettings = chosen
    }

    /** Who the lists are narrowed to: what the person chose last, on any front end. */
    var chosenPeople by mutableStateOf(remembered[OWNER_FILTER])
        private set

    fun choosePeople(chosen: Set<Long>) {
        remembered[OWNER_FILTER] = chosen
        chosenPeople = chosen
    }

    /** The newest payment of [account] on or before [date], to open its list at. */
    suspend fun paymentOn(
        account: Long,
        date: LocalDate,
    ): Long? =
        TransactionQueries(database)
            .page(TransactionFilter(AccountKey.Linked(account), to = date), 1)
            .rows
            .firstOrNull()
            ?.id
}
