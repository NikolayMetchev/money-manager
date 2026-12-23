package com.moneymanager.pages.transactions

import com.moneymanager.core.queries.PageAnchor
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionPosition
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.core.queries.TransactionRow
import com.moneymanager.core.queries.totals
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** How many rows more are read at a time. */
const val PART = 100
private const val MOST_AT_ONCE = 500

/** As much of the list as has been read. */
data class ListModel(
    val rows: List<RowModel> = emptyList(),
    /** Where to go on reading, or null at the end. */
    val older: TransactionPosition? = null,
    /** How far back a narrowed list has looked, when it stopped before the end. */
    val lookedTo: String? = null,
)

/** The list of all transactions that fit a filter, read a part at a time, newest first. */
class TransactionList(
    private val queries: TransactionQueries,
    private val dispatcher: CoroutineDispatcher,
) {
    /**
     * The first [shown] rows, or a part of them at least. A narrowed list that stopped before it had them looks [further]
     * times more.
     */
    suspend fun read(
        filter: TransactionFilter,
        shown: Int = PART,
        further: Int = 0,
    ): ListModel =
        withContext(dispatcher) {
            var model = part(filter, PageAnchor.Newest, shown.coerceIn(PART, MOST_AT_ONCE))
            var left = further
            var from = model.older

            // A list that is only further down goes on by itself, and one that stopped looking only when asked.
            fun goesOn() = model.lookedTo == null || left-- > 0
            while (model.rows.size < shown && from != null && goesOn()) {
                val next = part(filter, PageAnchor.Older(from), (shown - model.rows.size).coerceAtMost(MOST_AT_ONCE))
                model = next.copy(rows = model.rows + next.rows)
                from = model.older
            }
            model
        }

    private suspend fun part(
        filter: TransactionFilter,
        anchor: PageAnchor,
        size: Int,
    ): ListModel {
        val page = queries.page(filter, size, anchor)
        return ListModel(page.rows.map { rowModel(it, filter.account) }, page.older, page.lookedTo?.let(::day))
    }

    /** "7 transactions  Went out 87.30 GBP", of all that fit. */
    suspend fun totals(filter: TransactionFilter): String = withContext(dispatcher) { totalsSentence(queries.totals(filter)) }

    /** The rows of these, as for what was found to be refunded. */
    internal suspend fun rows(transactions: Collection<Long>): List<TransactionRow> = queries.rowsOf(transactions)
}
