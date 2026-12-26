package com.moneymanager.screens.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionPosition
import com.moneymanager.core.strategy.DifferingPart
import com.moneymanager.pages.accounts.PaymentFilter
import com.moneymanager.pages.accounts.PaymentWindow
import com.moneymanager.pages.setup.CatalogueLine
import com.moneymanager.pages.transactions.ListWindow
import kotlinx.datetime.LocalDate

// What each place keeps while the person is elsewhere.

/** What the list of accounts is narrowed to. */
internal class AccountsState {
    val cursor = Cursor()
    var query by mutableStateOf("")
    var asset by mutableStateOf<AssetKey?>(null)

    /** Whether the empty, unused and other accounts are listed too. */
    var everything by mutableStateOf(false)
}

/** Which payments of an account are shown, and where in them the person is. */
internal class AccountPageState(
    at: Long?,
) {
    val cursor = Cursor()
    var filter by mutableStateOf(PaymentFilter())
    var window by mutableStateOf(PaymentWindow(at = at))

    /** The line to choose once it is read, such as the payment that was jumped to. */
    var seek by mutableStateOf<String?>(at?.let { "payment $it" })

    fun narrow(to: PaymentFilter) {
        filter = to
        window = PaymentWindow()
        cursor.reset()
    }
}

/** Which transactions are listed, and where in them the person is. */
internal class TransactionsState {
    val cursor = Cursor()
    var filter by mutableStateOf(TransactionFilter())
        private set
    var window by mutableStateOf(ListWindow())

    /** The payments that are marked, to be changed together. */
    var marked by mutableStateOf(emptySet<Long>())

    fun narrow(to: TransactionFilter) {
        filter = to
        window = ListWindow()
        cursor.reset()
    }

    /** Starts the list at the newest of [date], from where it goes both ways. */
    fun jump(date: LocalDate) {
        window = ListWindow(top = TransactionPosition(date.toString(), Long.MAX_VALUE, Long.MAX_VALUE).encode())
        cursor.reset()
    }
}

/** What of a transaction's page is open. */
internal class TransactionPageState {
    val cursor = Cursor()
    var unfolded by mutableStateOf(emptySet<String>())

    /** The change that the page was last opened from, once its entry was brought into sight. */
    var shownChange: Long? = null

    fun toggle(key: String) {
        unfolded = if (key in unfolded) unfolded - key else unfolded + key
    }
}

/** Where the person is in the list of sources and in the report over it. */
internal class SourcesState {
    val cursor = Cursor()
    val report = Cursor()
    var query by mutableStateOf("")

    /** The source whose PDF text is being typed. */
    var typing by mutableStateOf<Long?>(null)
}

/** What was last read of the catalogue, and the last word of the shared strategies. */
internal class CatalogueState {
    var refreshes by mutableStateOf(0)
    var differences by mutableStateOf<Pair<CatalogueLine, List<DifferingPart>>?>(null)
    var shared by mutableStateOf<String?>(null)
}
