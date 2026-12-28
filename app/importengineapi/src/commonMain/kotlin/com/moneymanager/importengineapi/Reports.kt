package com.moneymanager.importengineapi

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.Unread
import kotlin.time.Instant

enum class RequestStatus {
    /** A preview that can be confirmed. */
    READY,

    /** Saved, as one change, or nothing to save. */
    SAVED,

    /** Something in the request is wrong, so none of it was saved. */
    REFUSED,

    /** The database changed after the preview: nothing was saved, and the request needs a fresh preview. */
    STALE,
}

/** What reading a request did to one source's records. Records of a removed source are gone. */
data class SourceReport(
    val source: SourceKey,
    val name: String,
    val new: Int,
    val changed: Int,
    val gone: Int,
    val same: Int,
    val unreadRows: Int,
    /** The same source counted by payment, which several records can be. */
    val payments: PaymentCounts = PaymentCounts(),
    /** The rows a rule left out, and why, as this request read them. */
    val leftOut: List<Unread> = emptyList(),
    /** The rows that couldn't be read, and why, as this request read them. */
    val unread: List<Unread> = emptyList(),
)

data class SetAsideRecord(
    val record: Long,
    val reason: String,
    /** The oldest record of the event, the same for all of its records. */
    val event: Long,
)

/** By how much an asset would not add up. Positive is more received than given. */
data class Unbalanced(
    val asset: String,
    val amount: BigDecimal,
)

/** One amount of a transaction, as it is shown. */
data class ShownAmount(
    val account: String,
    val asset: String,
    val amount: BigDecimal,
    val date: String,
    /** Null if only the date is known. */
    val time: Instant? = null,
)

/** A transaction as a report compares it. */
data class ShownTransaction(
    val date: String,
    val description: String,
    val voided: Boolean,
    val amounts: List<ShownAmount>,
)

/** How one transaction is different: [before] is null if it is made, and [after] if it goes. */
data class TransactionDifference(
    val transaction: Long,
    val before: ShownTransaction?,
    val after: ShownTransaction?,
    /** The request's sources that have it, or had it. None for what only an edit or a decision changed. */
    val causedBy: List<SourceKey> = emptyList(),
)

/**
 * All a screen or the command line needs, for a preview and a real save alike. A request that can't change a match, such as
 * a category, says only its status and whether it wrote anything.
 */
data class ImportReport(
    val status: RequestStatus,
    /** Why the request was refused. */
    val problems: List<String> = emptyList(),
    /** The transactions that two entities met in, if that is why a merge was refused. */
    val metIn: List<Long> = emptyList(),
    /** What the accounts that hold something else than before hold, of each asset. */
    val balanceChanges: List<BalanceChange> = emptyList(),
    /** Accounts that were listed and no longer are, as they are merged away or nothing is left of them. */
    val accountsGone: List<GoneAccount> = emptyList(),
    val sources: List<SourceReport> = emptyList(),
    val transactionsMade: List<Long> = emptyList(),
    val transactionsChanged: List<Long> = emptyList(),
    val transactionsRemoved: List<Long> = emptyList(),
    /** How each transaction that is made, changed or gone is different. */
    val differences: List<TransactionDifference> = emptyList(),
    /** By how much, if a request was refused for not adding up. */
    val unbalanced: List<Unbalanced> = emptyList(),
    /** The payments added that more than one of the request's sources has, so the sources add up to more than the whole. */
    val paymentsInSeveral: Int = 0,
    /** Records set aside, questions and lost decisions that this request caused. What was there before is in [waiting]. */
    val setAside: List<SetAsideRecord> = emptyList(),
    val matchSuggestions: List<MatchSuggestion> = emptyList(),
    val accountSuggestions: List<AccountSuggestion> = emptyList(),
    /** Decisions whose record or line is gone, waiting for a person. */
    val decisionsForReview: List<Long> = emptyList(),
    val waiting: Waiting = Waiting(),
    /** The accounts that a source of the request is a statement of, with their balances and checks. */
    val statementAccounts: List<AccountBalances> = emptyList(),
    /** An unexpected one is often a name or a code that wasn't recognised. */
    val newAccounts: List<NewAccount> = emptyList(),
    val newAssets: List<String> = emptyList(),
    /** Records of a comparison that a newer source of it now decides, and that no longer count. */
    val comparisonRecordsHidden: List<Long> = emptyList(),
    /** The keys of the typed records that the request saved, in its order, by which they are changed and removed. */
    val typedSources: List<SourceKey> = emptyList(),
    /** Whether anything was, or would be, written. */
    val changed: Boolean = false,
)

/** What one account holds of one asset, before and after. An [account] that isn't known has no id, and nor has such an [asset]. */
data class BalanceChange(
    val account: Long?,
    val name: String,
    val asset: Long?,
    val symbol: String,
    val before: BigDecimal,
    val after: BigDecimal,
)

data class GoneAccount(
    val account: Long,
    val name: String,
)

/** What confirming says when something was saved since the preview. */
fun staleReport() = ImportReport(RequestStatus.STALE, problems = listOf("The database changed after the preview"))
