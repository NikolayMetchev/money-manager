package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** A question for a person: are these records one event? */
data class MatchSuggestion(
    val kind: SuggestionKind,
    /** The records it is about, by id. */
    val records: List<Long>,
    /** For a fee, the amount that one side has and the other hasn't. */
    val difference: BigDecimal? = null,
)

/** Worked out from the records as they are now, and not stored. */
suspend fun MoneyManagerDatabase.matchSuggestions(): List<MatchSuggestion> = matchSuggestions(workOut())

/** How many questions wait for a person, of either kind. */
data class SuggestionCounts(
    val matches: Int,
    val accounts: Int,
)

/** Works everything out once for both counts. */
suspend fun MoneyManagerDatabase.suggestionCounts(): SuggestionCounts {
    val worked = workOut()
    return SuggestionCounts(matchSuggestions(worked).size, accountSuggestions(worked).size)
}

internal fun matchSuggestions(worked: WorkedOut): List<MatchSuggestion> =
    worked.matched.suggestions.map { suggestion ->
        MatchSuggestion(suggestion.kind, suggestion.records.map { it.id }, suggestion.difference)
    }
