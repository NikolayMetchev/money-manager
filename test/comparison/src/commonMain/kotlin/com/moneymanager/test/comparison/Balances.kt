package com.moneymanager.test.comparison

import com.moneymanager.bigdecimal.BigDecimal

/** What an account holds of one asset, both by name: an id of one app means nothing in the other. */
data class Holding(
    val account: String,
    val asset: String,
) {
    override fun toString(): String = "$account, $asset"
}

/** The balance of every account and asset. One that holds nothing is left out, so that an account nobody uses is no difference. */
class Balances(
    amounts: Iterable<Pair<Holding, BigDecimal>>,
) {
    private val byHolding: Map<Holding, BigDecimal> =
        amounts
            .groupingBy { it.first }
            .fold(BigDecimal.ZERO) { sum, [_, amount] -> sum + amount }
            .filterValues { it.compareTo(BigDecimal.ZERO) != 0 }

    val holdings: Set<Holding> get() = byHolding.keys

    operator fun get(holding: Holding): BigDecimal = byHolding[holding] ?: BigDecimal.ZERO
}

/** A balance that isn't the same in both apps. */
data class Difference(
    val holding: Holding,
    val old: String,
    val new: String,
) {
    override fun toString(): String = "$holding: was $old, is $new"
}

/** Every balance of [old] that [new] doesn't have the same, by account and asset. */
fun differences(
    old: Balances,
    new: Balances,
): List<Difference> =
    (old.holdings + new.holdings)
        .filter { old[it].compareTo(new[it]) != 0 }
        .map { Difference(it, old[it].plain(), new[it].plain()) }
        .sortedBy { it.holding.toString() }

/** The amount without the trailing zeros of the 18 places every asset is stored at. */
fun BigDecimal.plain(): String {
    val text = toString()
    return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
}
