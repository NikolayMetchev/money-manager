package com.moneymanager.core.queries

import com.moneymanager.bigdecimal.BigDecimal
import kotlin.time.Instant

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

/** One amount of one transaction. [balanceAfter] is set when one account is listed, on that account's own amounts. */
data class LegLine(
    val id: Long,
    val account: AccountName,
    val asset: AssetName,
    val amount: BigDecimal,
    /** What the account's own statement says, else the transaction's date. */
    val date: String,
    /** Null if only the date is known. */
    val time: Instant?,
    val balanceAfter: BigDecimal? = null,
    /** What the amount was made of. It never counts by itself. */
    val parts: List<Part> = emptyList(),
)

internal fun instantOf(
    timestamp: Long,
    dateOnly: Long,
): Instant? = if (dateOnly == 1L) null else Instant.fromEpochMilliseconds(timestamp)

internal fun accountKey(
    id: Long?,
    name: String,
): AccountKey = id?.let { AccountKey.Linked(it) } ?: AccountKey.Named(name)

internal fun assetKey(
    id: Long?,
    symbol: String,
): AssetKey = id?.let { AssetKey.Linked(it) } ?: AssetKey.Named(symbol)

/** The form the SQL compares an asset filter with. */
internal fun AssetKey?.sqlKey(): String =
    when (this) {
        null -> ""
        is AssetKey.Linked -> "i$id"
        is AssetKey.Named -> "n$symbol"
    }

/** SQLite takes a limited number of values in one `IN`, so ids are asked for in parts. */
internal const val IN_LIMIT = 500

/** The most rows that one [TransactionQueries.page] holds. */
const val MAX_PAGE_ROWS = IN_LIMIT
