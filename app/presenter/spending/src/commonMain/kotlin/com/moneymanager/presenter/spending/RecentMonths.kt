package com.moneymanager.presenter.spending

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.setup.withAllIn
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SpendingQueries
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** How many of the largest categories are named. The rest are one line. */
private const val NAMED = 4

private const val NO_CATEGORY = "No category yet"

/** One line of what went out: what it came to in the two months, and how long its bar is, from 0 to 1. */
data class SpentLine(
    /** Null for what has no category, and for the rest taken together. */
    val category: Long?,
    val name: String,
    val now: Figure,
    val before: Figure,
    val bar: Float,
)

/** What one currency did in the month and the one before. */
data class SpentCurrency(
    val currency: AssetKey,
    val symbol: String,
    val cameIn: Figure,
    val cameInBefore: Figure,
    val wentOut: Figure,
    val wentOutBefore: Figure,
    /** The largest categories, with what has none always among them. */
    val lines: List<SpentLine>,
)

/** The month of the newest payment beside the one before. */
data class RecentMonths(
    val month: Period,
    val before: Period,
    val currencies: List<SpentCurrency>,
    val leftOut: List<String>,
)

/** Null when there is no payment to say anything about. */
suspend fun recentMonths(
    database: LedgerDatabase,
    today: LocalDate,
    people: Set<Long>,
): RecentMonths? =
    withContext(ioDispatcher) {
        val queries = SpendingQueries(database)
        val newest = queries.paymentDayNear(today) ?: return@withContext null
        val month = Period.month(newest)
        val before = month.previous()
        val [now, then] = queries.periods(listOf(month.span, before.span), people)
        val categories = database.repositories.categories.nodes()
        val defaultCurrency = SetupQueries(database).defaults().currency
        val currencies =
            currenciesOf(listOf(now, then), defaultCurrency).map { asset ->
                val key = asset.key
                val tree = Tree(categories, now.of(key), then.of(key), asset, Side.OUT).rows()
                val previous = Tree(categories, then.of(key), now.of(key), asset, Side.OUT).rows().associateBy { it.category }
                val none = tree.filter { it.category == null }
                val named = tree.filter { it.category != null }.take(NAMED - none.size)
                val rest = tree.filterNot { it in named || it in none }

                val shown = named + none
                val largest = largestOf(now.of(key).groupBy { it.category }.map { [_, list] -> list.total { it.wentOut } })
                val lines =
                    shown.map { row ->
                        SpentLine(
                            row.category,
                            if (row.category == null) NO_CATEGORY else row.name,
                            row.amount,
                            previous[row.category]?.amount ?: asset.written(ZERO),
                            row.bar.coerceAtLeast(0f),
                        )
                    }
                val others =
                    rest.takeIf { it.isNotEmpty() }?.let {
                        val all = it.mapNotNull { row -> row.category }.flatMapTo(mutableSetOf<Long?>()) { id -> categories.withAllIn(id) }
                        val value = now.of(key).filter { line -> line.category in all }.total { line -> line.wentOut }
                        val older = then.of(key).filter { line -> line.category in all }.total { line -> line.wentOut }
                        SpentLine(
                            null,
                            if (it.size == 1) "1 more category" else "${it.size} more categories",
                            asset.written(value),
                            asset.written(older),
                            fraction(value, largest).coerceIn(0f, 1f),
                        )
                    }
                SpentCurrency(
                    key,
                    asset.symbol,
                    asset.written(now.cameIn(key)),
                    asset.written(then.cameIn(key)),
                    asset.written(now.wentOut(key)),
                    asset.written(then.wentOut(key)),
                    // What has no category is last, after what is left over.
                    lines.filter { it.name != NO_CATEGORY } + listOfNotNull(others) + lines.filter { it.name == NO_CATEGORY },
                )
            }
        RecentMonths(month, before, currencies, leftOut(queries.gaps(month.span, people)))
    }
