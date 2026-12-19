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

internal fun matchSuggestions(worked: WorkedOut): List<MatchSuggestion> =
    worked.matched.suggestions.map { suggestion ->
        MatchSuggestion(suggestion.kind, suggestion.records.map { it.id }, suggestion.difference)
    }
