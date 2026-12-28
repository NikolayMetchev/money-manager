package com.moneymanager.presenter.parts

import com.moneymanager.bigdecimal.BigDecimal

/** How many amounts of a page are shown before the rest are asked for. */
const val MOST_AMOUNTS = 10

/**
 * The places in [items] of the [MOST_AMOUNTS] largest, in the order of [items]. Numbers of different assets can't be
 * compared, so the largest of each asset comes before the second of any.
 */
fun <T> largest(
    items: List<T>,
    asset: (T) -> Any?,
    amount: (T) -> BigDecimal,
): List<Int> {
    if (items.size <= MOST_AMOUNTS) return items.indices.toList()
    val rank = mutableMapOf<Int, Int>()
    items.indices.groupBy { asset(items[it]) }.values.forEach { same ->
        same.sortedByDescending { amount(items[it]).abs() }.forEachIndexed { place, at -> rank[at] = place }
    }
    return items.indices
        .sortedWith(compareBy<Int> { rank.getValue(it) }.thenByDescending { amount(items[it]).abs() })
        .take(MOST_AMOUNTS)
        .sorted()
}
