package com.moneymanager.importengineapi

import com.moneymanager.domain.model.SourceKey

/** What one source of a request comes to, counting payments. */
data class PaymentCounts(
    val added: Int = 0,
    val changed: Int = 0,
    /** There already, and as it was. */
    val known: Int = 0,
    val removed: Int = 0,
)

/** What waits for a person that was waiting before the request too. */
data class Waiting(
    val setAside: List<SetAsideRecord> = emptyList(),
    val matchSuggestions: List<MatchSuggestion> = emptyList(),
    val accountSuggestions: List<AccountSuggestion> = emptyList(),
    val decisionsForReview: List<Long> = emptyList(),
)

/** An account that the request makes, with what is known of it. */
data class NewAccount(
    val account: Long,
    val name: String,
    /** The sources that are a statement of it, so it is one of one's own. */
    val statementOf: List<SourceKey>,
    /** The sources that name it, statements or not. */
    val namedBy: List<SourceKey>,
    /** Its numbers and other identifiers, as type and value: "IBAN" to "GB29 ...". */
    val identifiers: List<Pair<String, String>>,
    /** How many payments it has. */
    val payments: Int,
    /** "Is it the same as one there is?" */
    val suggestion: AccountSuggestion?,
)

/** An account that a source of the request is a statement of: what it holds, and whether its statements agree. */
data class AccountBalances(
    val account: Long,
    val name: String,
    /** What it holds of each asset, also those that don't change. */
    val balances: List<BalanceChange>,
    /** [checkBalances] of it, before the request and after. */
    val checksBefore: List<BalanceCheck>,
    val checks: List<BalanceCheck>,
)
