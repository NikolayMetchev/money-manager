package com.moneymanager.importengineapi

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.observationmatcher.SuggestionKind

/** Why two accounts could be one. */
enum class SameAccountReason {
    /** The same two names keep matching: records would be one event if they were one account. */
    KEEP_MATCHING,

    /** A name of one is nearly the same as a name of the other. */
    NEARLY_SAME_NAME,
}

data class AccountSuggestion(
    val first: Long,
    val second: Long,
    val reason: SameAccountReason,
    /** The records that were matched as one event and set aside, for [SameAccountReason.KEEP_MATCHING]. */
    val records: List<Long> = emptyList(),
)

/** A question for a person: are these records one event? */
data class MatchSuggestion(
    val kind: SuggestionKind,
    /** The records it is about, by id. */
    val records: List<Long>,
    /** For a fee, the amount that one side has and the other hasn't. */
    val difference: BigDecimal? = null,
)
