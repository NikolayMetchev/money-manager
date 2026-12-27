package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.importengineapi.MatchSuggestion
import com.moneymanager.observationmatcher.plain

/** Each question once: the two halves of money that passed through an account can ask the same one. */
internal fun matchSuggestions(worked: WorkedOut): List<MatchSuggestion> =
    worked.matched.suggestions
        .map { suggestion ->
            MatchSuggestion(suggestion.kind, suggestion.records.map { it.id }, suggestion.difference?.let { BigDecimal(it.plain()) })
        }.distinct()
        .sortedWith(MATCH_ORDER)
