package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.observationmatcher.SuggestionKind
import com.moneymanager.observationmatcher.plain

/** A question for a person: are these records one event? */
data class MatchSuggestion(
    val kind: SuggestionKind,
    /** The records it is about, by id. */
    val records: List<Long>,
    /** For a fee, the amount that one side has and the other hasn't. */
    val difference: BigDecimal? = null,
)

/** Each question once: the two halves of money that passed through an account can ask the same one. */
internal fun matchSuggestions(worked: WorkedOut): List<MatchSuggestion> =
    worked.matched.suggestions
        .map { suggestion ->
            MatchSuggestion(suggestion.kind, suggestion.records.map { it.id }, suggestion.difference?.let { BigDecimal(it.plain()) })
        }.distinct()
        .sortedWith(MATCH_ORDER)
