package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.importengineapi.AccountSuggestion
import com.moneymanager.importengineapi.MatchSuggestion
import com.moneymanager.importengineapi.SameAccountReason
import com.moneymanager.observationmatcher.SuggestionKind

/** "Are these one?", of records and of accounts, always in the same order. */
data class Suggestions(
    val matches: List<MatchSuggestion>,
    val accounts: List<AccountSuggestion>,
)

/**
 * The questions that wait for a person. Every change that can alter them matches everything anyway, and keeps what it found,
 * so they are only read. After a location changed, nothing was matched yet: they are worked out, until the next change does.
 */
suspend fun LedgerDatabase.suggestions(): Suggestions =
    transactionWithResult {
        if (read.suggestionsQueries.suggestionsAreOutdated().awaitAsOne()) {
            suggestionsOf(workOut())
        } else {
            val kept = keptSuggestions().values
            Suggestions(kept.mapNotNull { it.match() }.sortedWith(MATCH_ORDER), kept.mapNotNull { it.account() }.sortedWith(ACCOUNT_ORDER))
        }
    }

/** What matching everything asks. The accounts are compared with the transactions as they are stored. */
internal suspend fun LedgerDatabase.suggestionsOf(worked: WorkedOut): Suggestions =
    Suggestions(matchSuggestions(worked), accountSuggestions(worked))

/** Keeps what a change worked out, once everything else of the change is written. Only what differs is written. */
internal suspend fun LedgerDatabase.keepSuggestions(worked: WorkedOut) {
    val queries = write.suggestionsQueries
    val suggestions = suggestionsOf(worked)
    val wanted = (suggestions.matches.map { it.kept() } + suggestions.accounts.map { it.kept() }).toMutableSet()
    for ([id, kept] in keptSuggestions()) {
        if (!wanted.remove(kept)) queries.deleteSuggestion(id)
    }
    for (suggestion in wanted) {
        queries.insertSuggestion(suggestion.kind)
        val id = read.ledgerQueries.lastId().awaitAsOne()
        suggestion.records.forEachIndexed { position, record -> queries.insertSuggestionRecord(id, position.toLong(), record) }
        suggestion.difference?.let { queries.insertSuggestionDifference(id, it) }
        suggestion.accounts?.let { [first, second] -> queries.insertSuggestionAccounts(id, first, second) }
    }
    queries.suggestionsAreUpToDate()
}

/** A suggestion of either sort, as it is stored. */
private data class KeptSuggestion(
    val kind: String,
    val records: List<Long>,
    val difference: String? = null,
    val accounts: Pair<Long, Long>? = null,
)

private suspend fun LedgerDatabase.keptSuggestions(): Map<Long, KeptSuggestion> {
    val records =
        read.suggestionsQueries
            .suggestionRecords()
            .awaitAsList()
            .groupBy({ it.suggestion_id }, { it.record_id })
    return read.suggestionsQueries.suggestions().awaitAsList().associate { row ->
        val accounts = row.account_id?.let { first -> row.other_account_id?.let { first to it } }
        row.id to KeptSuggestion(row.kind, records[row.id].orEmpty(), row.difference, accounts)
    }
}

private fun MatchSuggestion.kept() = KeptSuggestion(kind.name, records, difference?.toString())

private fun AccountSuggestion.kept() = KeptSuggestion(reason.name, records, accounts = first to second)

private fun KeptSuggestion.match(): MatchSuggestion? =
    if (accounts == null) MatchSuggestion(SuggestionKind.valueOf(kind), records, difference?.let(::BigDecimal)) else null

private fun KeptSuggestion.account(): AccountSuggestion? =
    accounts?.let { [first, second] -> AccountSuggestion(first, second, SameAccountReason.valueOf(kind), records) }

private val RECORD_ORDER =
    Comparator<List<Long>> { first, second ->
        first.zip(second).firstNotNullOfOrNull { [a, b] -> a.compareTo(b).takeIf { it != 0 } } ?: first.size.compareTo(second.size)
    }

internal val MATCH_ORDER: Comparator<MatchSuggestion> = compareBy<MatchSuggestion> { it.kind }.thenBy(RECORD_ORDER) { it.records }

internal val ACCOUNT_ORDER: Comparator<AccountSuggestion> = compareBy({ it.reason }, { it.first }, { it.second })
