package com.moneymanager.domain.model.accounts

import com.moneymanager.bigdecimal.BigDecimal

/** Which account is meant. Amounts name an account of ours, or only words; a comparison source keeps accounts of its own. */
sealed interface AccountKey {
    data class Linked(
        val id: Long,
    ) : AccountKey

    /** An account that legs only name, such as Unidentified. */
    data class Named(
        val name: String,
    ) : AccountKey

    data class Comparison(
        val id: Long,
    ) : AccountKey
}

/** Which asset an amount is in: one of ours, or only the text a source used. */
sealed interface AssetKey {
    data class Linked(
        val id: Long,
    ) : AssetKey

    data class Named(
        val symbol: String,
    ) : AssetKey
}

/** An asset as it is written: its [kind] and [decimals] decide the order assets come in and how an amount is shown. */
data class AssetName(
    val key: AssetKey,
    val symbol: String,
    val kind: String? = null,
    val decimals: Int? = null,
)

data class Amount(
    val asset: AssetName,
    val value: BigDecimal,
)

/** An account as it is named. [told] is what tells it from another with the same name, and is empty if none has it. */
data class AccountName(
    val key: AccountKey,
    val name: String,
    val told: String = "",
)

fun accountKey(
    id: Long?,
    name: String,
): AccountKey = id?.let { AccountKey.Linked(it) } ?: AccountKey.Named(name)

fun assetKey(
    id: Long?,
    symbol: String,
): AssetKey = id?.let { AssetKey.Linked(it) } ?: AssetKey.Named(symbol)

/** The entity that [id] is after [merges], which maps each merged one to what it was merged into. */
fun survivor(
    id: Long,
    merges: Map<Long, Long>,
): Long = generateSequence(id) { merges[it] }.take(merges.size + 1).last()
