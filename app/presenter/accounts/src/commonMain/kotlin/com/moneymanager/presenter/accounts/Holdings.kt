package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Standing

/** What an account holds, or held, of one asset. */
data class Holding(
    val asset: AssetName,
    val amount: Figure,
    /** Whether the statements agree, or null if none says. */
    val standing: Standing?,
)

/**
 * What an account holds of many assets, apart from what it no longer holds. With no more than [SHOWN_ASSETS] of them, all
 * that it holds is the answer at the top, and there is nothing to list.
 */
data class Holdings(
    /** Those shown at once, when there are more than the answer can hold. */
    val listed: List<Holding>,
    /** Further ones that it holds, folded. */
    val more: List<Holding>,
    /** What it no longer holds, folded. */
    val gone: List<Holding>,
) {
    val isEmpty: Boolean get() = listed.isEmpty() && more.isEmpty() && gone.isEmpty()
}

/** How many assets of a long list are shown before the rest is folded. */
private const val LISTED_ASSETS = 3

private fun Amount.isHeld(): Boolean = value.compareTo(BigDecimal.ZERO) != 0

/** What the answer says: what is held, or, holding nothing, the first asset at nothing. */
internal fun answered(balances: List<Amount>): List<Figure> {
    val held = balances.filter { it.isHeld() }
    return when {
        held.size > SHOWN_ASSETS -> listOf(held.first().written())
        held.isEmpty() -> balances.take(1).map { it.written() }
        else -> held.map { it.written() }
    }
}

internal fun holdings(
    balances: List<Amount>,
    checks: List<BalanceCheck>,
): Holdings {
    val [held, gone] = balances.partition { it.isHeld() }

    fun holding(amount: Amount): Holding {
        val of = checks.filter { it.asset == amount.asset.symbol }
        val standing =
            when {
                of.isEmpty() -> null
                of.any { it.breaks.isNotEmpty() } -> Standing.DIFFERS
                of.any { it.unreconciled != null } -> Standing.UNEXPLAINED
                else -> Standing.AGREES
            }
        return Holding(amount.asset, amount.written(), standing)
    }
    val long = held.size > SHOWN_ASSETS
    return Holdings(
        if (long) held.take(LISTED_ASSETS).map(::holding) else emptyList(),
        if (long) held.drop(LISTED_ASSETS).map(::holding) else emptyList(),
        // One asset that holds nothing is the answer itself.
        if (held.isEmpty() && gone.size == 1) emptyList() else gone.map(::holding),
    )
}
