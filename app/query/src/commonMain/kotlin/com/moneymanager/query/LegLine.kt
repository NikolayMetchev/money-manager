package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import kotlin.time.Instant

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
    /** For a fee, the amount that it was charged on, where its source says which. */
    val chargedOn: Long? = null,
)

internal fun instantOf(
    timestamp: Long,
    dateOnly: Long,
): Instant? = if (dateOnly == 1L) null else Instant.fromEpochMilliseconds(timestamp)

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
