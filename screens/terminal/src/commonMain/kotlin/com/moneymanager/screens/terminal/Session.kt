package com.moneymanager.screens.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.frame.Navigation
import com.moneymanager.pages.frame.OWNER_FILTER
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.history.ChangePages
import com.moneymanager.pages.history.HISTORY_FILTER
import com.moneymanager.pages.history.HistoryPages
import com.moneymanager.pages.history.HistorySettings
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.pages.sources.Outside
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.transactions.TransactionList
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.tasks.TaskManager
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** The places that the terminal has, in tab order. */
internal val PLACES = listOf(Place.ACCOUNTS, Place.TRANSACTIONS, Place.SOURCES, Place.HISTORY, Place.SET_UP)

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
) {
    var navigation by mutableStateOf(Navigation<Shown>(Shown.AtPlace(PLACES.first())))

    val place: Place
        get() =
            when (val shown = navigation.current) {
                is Shown.AtPlace -> shown.place
                is Shown.AtPage -> shown.place
            }

    fun goTo(place: Place) {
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
        apply: (Set<T>) -> Unit,
    ) {
        picker = OpenPicker(MultiSelect(title, items, chosen, single), apply)
    }

    private var made: Pages? = null

    fun pages(ledger: Ledger): Pages = made?.takeIf { it.ledger === ledger } ?: Pages(this, ledger).also { made = it }

    val accountsState = AccountsState()
    val accountPages = mutableMapOf<AccountRef, AccountPageState>()
    val transactionPages = mutableMapOf<Long, TransactionPageState>()
    val sourcePageCursors = mutableMapOf<Long, Cursor>()
    val transactionsState = TransactionsState()
    val sourcesState = SourcesState()
    val historyState = HistoryState()
    val changePages = mutableMapOf<Long, ChangeState>()
    val setUpCursor = Cursor()
}

/** The page models of one database. */
internal class Pages(
    session: Session,
    val ledger: Ledger,
) {
    private val opened = session.opened
    private val database = ledger.database
    private val stamp = { ChangeStamp(Clock.System.now(), opened.device()) }
    private val today: () -> LocalDate = { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    private val remembered = opened.memory.database(ledger.location)

    val accounts = AccountsPages(ledger, today, stamp)
    val transactions = TransactionList(TransactionQueries(database), ioDispatcher)
    val setup = SetupQueries(database)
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
