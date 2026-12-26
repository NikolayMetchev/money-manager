package com.moneymanager.pages.transactions

import com.moneymanager.core.queries.NotCounted
import com.moneymanager.core.queries.PageAnchor
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionPage
import com.moneymanager.core.queries.TransactionPosition
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.core.queries.TransactionRow
import com.moneymanager.core.queries.ids
import com.moneymanager.core.queries.notCounted
import com.moneymanager.core.queries.totals
import com.moneymanager.pages.parts.counted
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** How many rows more are read at a time. */
const val PART = 100

/** The most payments that are kept in memory, however long the list is. */
const val MOST_KEPT = 500

/**
 * Which part of the list is kept: the [size] rows below [top], which is an encoded position, or from the newest without
 * one. [at] asks for the rows around one payment instead, and [further] how many times more a narrowed list that stopped
 * looking is to look.
 */
data class ListWindow(
    val top: String? = null,
    val size: Int = PART,
    val further: Int = 0,
    val at: Long? = null,
)

/** As much of the list as is kept. */
data class ListModel(
    val rows: List<RowModel> = emptyList(),
    /** To ask for when the end comes near, or null when nothing older is left to read by itself. */
    val older: ListWindow? = null,
    /** To ask for when the start comes near, or null when the list starts at the newest. */
    val newer: ListWindow? = null,
    /** How far back a narrowed list has looked, when it stopped before the end. */
    val lookedTo: String? = null,
    /** To ask for to look further. */
    val further: ListWindow? = null,
)

/** The list of all transactions that fit a filter, newest first. Only a window of it is ever read. */
class TransactionList(
    private val queries: TransactionQueries,
    private val dispatcher: CoroutineDispatcher,
) {
    /** The rows of [window]. What isn't counted is among them, each at its date. */
    suspend fun read(
        filter: TransactionFilter,
        window: ListWindow = ListWindow(),
    ): ListModel =
        withContext(dispatcher) {
            val around = window.at?.let { around(filter, it) }
            val top = if (around == null) window.top?.let(TransactionPosition::decode) else around.top
            var page =
                around?.page
                    ?: queries.page(filter, window.size.coerceIn(1, MOST_KEPT), top?.let(PageAnchor::Older) ?: PageAnchor.Newest)
            val wanted = if (around == null) window.size.coerceAtMost(MOST_KEPT) else page.rows.size
            var rows = page.rows
            var left = window.further

            // A list that is only further down goes on by itself, and one that stopped looking only when asked.
            fun goesOn() = page.lookedTo == null || left-- > 0
            var from = page.older
            while (rows.size < wanted && from != null && goesOn()) {
                page = queries.page(filter, wanted - rows.size, PageAnchor.Older(from))
                rows = rows + page.rows
                from = page.older
            }
            val stopped = page.lookedTo
            val more =
                when {
                    page.older == null || stopped != null -> null

                    // Once it holds the most, the newest of them make room for older ones.
                    rows.size >= MOST_KEPT -> ListWindow(rows[PART - 1].position?.encode(), MOST_KEPT)

                    else -> ListWindow(top?.encode(), (rows.size + PART).coerceAtMost(MOST_KEPT))
                }
            val waiting = waiting(filter, rows, top != null, page.older != null, stopped)
            ListModel(
                waiting.mergedWith(rows.map { it to rowModel(it, filter.account) }),
                older = more,
                newer = top?.let { earlier(filter, rows, it, window.size) },
                lookedTo = stopped?.let(::day),
                further = stopped?.let { ListWindow(top?.encode(), window.size, window.further + 1) },
            )
        }

    private class Around(
        val page: TransactionPage,
        /** The row above the first one, or null if the list starts there. */
        val top: TransactionPosition?,
    )

    /** The rows around [transaction], or null if the list doesn't keep it. */
    private suspend fun around(
        filter: TransactionFilter,
        transaction: Long,
    ): Around? {
        if (filter.notCounted) return null
        val page =
            try {
                queries.page(filter, PART, PageAnchor.At(transaction))
            } catch (_: IllegalArgumentException) {
                return null
            }
        val first = page.rows.firstOrNull()?.position ?: return null
        val above = if (page.newer == null) emptyList() else queries.page(filter, 1, PageAnchor.Newer(first)).rows
        return Around(page, above.lastOrNull()?.position)
    }

    /** The window that starts a part higher than the one that starts below [top]. */
    private suspend fun earlier(
        filter: TransactionFilter,
        rows: List<TransactionRow>,
        top: TransactionPosition,
        size: Int,
    ): ListWindow {
        val grown = (size + PART).coerceAtMost(MOST_KEPT)
        val first = rows.firstOrNull()?.position ?: top
        val above = queries.page(filter, PART + 1, PageAnchor.Newer(first))
        val from =
            when {
                above.rows.size > PART -> above.rows.first().position
                else -> above.newer
            }
        return ListWindow(from?.encode(), grown)
    }

    /** What isn't counted and belongs among [rows]: between their days, or beyond them at an end of the list. */
    private suspend fun waiting(
        filter: TransactionFilter,
        rows: List<TransactionRow>,
        newerLeft: Boolean,
        olderLeft: Boolean,
        lookedTo: String?,
    ): List<NotCounted> {
        val newest = rows.firstOrNull()?.date
        val oldest = rows.lastOrNull()?.date ?: lookedTo
        return queries.notCounted(filter).filter { event ->
            (!newerLeft || (newest != null && event.date < newest)) &&
                (!olderLeft || (oldest != null && event.date >= oldest))
        }
    }

    /** Both are newest first, and what waits comes before the payments of its day. */
    private fun List<NotCounted>.mergedWith(payments: List<Pair<TransactionRow, RowModel>>): List<RowModel> {
        val merged = mutableListOf<RowModel>()
        var next = 0
        for ([row, model] in payments) {
            while (next < size && this[next].date >= row.date) merged += rowModel(this[next++])
            merged += model
        }
        while (next < size) merged += rowModel(this[next++])
        return merged
    }

    /** "7 transactions  Went out 87.30 GBP", of all that fit. */
    suspend fun totals(filter: TransactionFilter): String =
        withContext(dispatcher) { totalsSentence(queries.totals(filter), queries.notCounted(filter).size) }

    /** "Without the filters there are 1,204", for when nothing fits them. [people] is no filter of the list. */
    suspend fun unfiltered(people: Set<Long> = emptySet()): String =
        withContext(dispatcher) {
            val everything = TransactionFilter(people = people)
            val count = queries.totals(everything).count + queries.notCounted(everything).size
            "Without the filters there ${if (count == 1) "is" else "are"} ${counted(count)}"
        }

    /** Every payment that fits, to choose all of them. */
    suspend fun all(filter: TransactionFilter): Set<Long> = withContext(dispatcher) { queries.ids(filter) }

    /** The rows of these, as for what was found to be refunded. */
    internal suspend fun rows(transactions: Collection<Long>): List<TransactionRow> = queries.rowsOf(transactions)
}
