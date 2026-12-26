package com.moneymanager.pages.search

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.SourceQueries
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.core.queries.typedSize
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import com.moneymanager.pages.transactions.ListModel
import com.moneymanager.pages.transactions.ListWindow
import com.moneymanager.pages.transactions.TransactionList
import com.moneymanager.pages.transactions.TransactionListRef
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** How many payments search shows before the list of them all is asked for. */
const val PAYMENTS_SHOWN = 20

/** The payments that have the words in them, as the list of transactions finds them. */
data class FoundPayments(
    val list: ListModel,
    /** Where all of them are, when there are more than are shown. */
    val all: TransactionListRef?,
    /** Said over them, such as that an amount was looked for too. */
    val said: String,
)

/** The one search over everything. It reads only, and whose things are shown doesn't narrow it. */
class SearchPages(
    private val database: MoneyManagerDatabase,
    private val accounts: AccountsPages,
    private val dispatcher: CoroutineDispatcher = ioDispatcher,
) {
    private val payments = TransactionList(TransactionQueries(database), dispatcher)

    suspend fun index(): SearchIndex =
        withContext(dispatcher) {
            val list = accounts.list(emptySet())
            val every = list.groups.flatMap { it.accounts } + list.empty + list.unused + list.others
            SearchIndex(every, SetupQueries(database).peopleToArrange(), SourceQueries(database).listing())
        }

    /** The newest payments that fit [query]: by the words, and by the amount where it is one. */
    suspend fun payments(query: String): FoundPayments {
        val filter = TransactionFilter(text = query.trim())
        val list = payments.read(filter, ListWindow(size = PAYMENTS_SHOWN))
        val size = typedSize(query)
        val said =
            listOfNotNull(
                size?.let { "Also those of ${figure(it, "", signs = Signs.NONE).number}" },
                list.lookedTo?.let { "Looked back to $it" },
            ).joinToString("  ·  ")
        val more = list.older != null || list.further != null
        return FoundPayments(list, TransactionListRef(filter).takeIf { more }, said)
    }
}
