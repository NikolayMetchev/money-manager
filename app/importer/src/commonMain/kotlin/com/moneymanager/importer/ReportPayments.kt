package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.database.sql.ReportLegs
import com.moneymanager.database.survivorOf
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.Unread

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

/** Which sources have each transaction and name each account at one moment. */
internal class Payments(
    /** The accounts, by their ids, of each transaction. */
    val accountsIn: Map<Long, List<Long>>,
    /** The ids of the sources whose records make each transaction. */
    val sources: Map<Long, List<Long>>,
    val accounts: List<AccountSource>,
)

internal data class AccountSource(
    val account: Long,
    val source: Long,
    val statement: Boolean,
)

internal suspend fun MoneyManagerDatabase.paymentsNow(legs: List<ReportLegs>): Payments {
    val merges = activeMerges()
    return Payments(
        legs.groupBy({ it.transaction_id }, { it.account_id }).mapValues { [_, ids] -> ids.filterNotNull().distinct() },
        reportQueries.reportTransactionSources().awaitAsList().groupBy({ it.transaction_id }, { it.source_id }),
        reportQueries
            .reportAccountSources()
            .awaitAsList()
            .map { AccountSource(survivorOf(it.account_id, merges), it.source_id, it.statement) },
    )
}

internal suspend fun MoneyManagerDatabase.waitingNow(): Waiting {
    val suggestions = suggestions()
    return Waiting(
        ledgerQueries.setAsideRecords().awaitAsList().map { SetAsideRecord(it.record_id, it.reason, it.event_record_id) },
        suggestions.matches,
        suggestions.accounts,
        decisionsQueries.decisionsForReview().awaitAsList().map { it.decision_id },
    )
}

/** The rows a rule left out, for each source that the request reads. */
internal fun ImportRequest.leftOutRows(): Map<SourceKey, List<Unread>> =
    (files.map { it.batch.source to it.skipped } + downloads.map { it.batch.source to it.skipped })
        .associate { [source, skipped] -> source to skipped.map { [row, reason] -> Unread(row, reason) } }

internal fun ImportRequest.unreadRows(): Map<SourceKey, List<Unread>> =
    (files.map { it.batch } + downloads.map { it.batch }).associate { it.source to it.unread }

private fun Snapshot.keysById(): Map<Long, SourceKey> = sources.entries.associate { it.value.id to it.key }

private fun sourcesOf(
    transaction: Long,
    snapshot: Snapshot,
    keys: Map<Long, SourceKey>,
): List<SourceKey> =
    snapshot.payments.sources[transaction]
        .orEmpty()
        .mapNotNull(keys::get)

internal fun differences(
    transactions: List<Long>,
    involved: Set<SourceKey>,
    before: Snapshot,
    after: Snapshot,
): List<TransactionDifference> {
    val keysBefore = before.keysById()
    val keysAfter = after.keysById()
    return transactions.sorted().map { id ->
        val causes = (sourcesOf(id, before, keysBefore) + sourcesOf(id, after, keysAfter)).filter { it in involved }.distinct()
        TransactionDifference(id, before.transactions[id], after.transactions[id], causes.sortedBy { it.value })
    }
}

internal fun paymentCounts(
    involved: Set<SourceKey>,
    before: Snapshot,
    after: Snapshot,
): Map<SourceKey, PaymentCounts> {
    fun bySource(snapshot: Snapshot): Map<SourceKey, Set<Long>> {
        val keys = snapshot.keysById()
        val found = mutableMapOf<SourceKey, MutableSet<Long>>()
        for (id in snapshot.payments.sources.keys) {
            for (key in sourcesOf(id, snapshot, keys)) if (key in involved) found.getOrPut(key) { mutableSetOf() }.add(id)
        }
        return found
    }
    val had = bySource(before)
    val has = bySource(after)
    return involved.associateWith { key ->
        val now = has[key].orEmpty()
        val added = now.count { it !in before.transactions }
        val changed = now.count { id -> before.transactions[id]?.let { it != after.transactions[id] } == true }
        PaymentCounts(added, changed, now.size - added - changed, had[key].orEmpty().count { it !in after.transactions })
    }
}

internal fun paymentsInSeveral(
    made: List<Long>,
    named: Set<SourceKey>,
    after: Snapshot,
): Int {
    val keys = after.keysById()
    return made.count { id -> sourcesOf(id, after, keys).count { it in named } > 1 }
}

internal suspend fun MoneyManagerDatabase.newAccounts(
    before: Snapshot,
    after: Snapshot,
): List<NewAccount> {
    val new = after.accounts - before.accounts.keys
    if (new.isEmpty()) return emptyList()
    val keys = after.keysById()
    val named = after.payments.accounts.groupBy { it.account }
    val payments =
        after.payments.accountsIn.values
            .flatten()
            .groupingBy { it }
            .eachCount()
    return new
        .map { [id, name] ->
            val sources = named[id].orEmpty()
            NewAccount(
                id,
                name,
                statementOf =
                    sources
                        .filter { it.statement }
                        .mapNotNull { keys[it.source] }
                        .distinct()
                        .sortedBy { it.value },
                namedBy = sources.mapNotNull { keys[it.source] }.distinct().sortedBy { it.value },
                identifiers =
                    reportQueries.reportAccountIdentifiers(id).awaitAsList().map { it.name to it.identifier_value },
                payments = payments[id] ?: 0,
                suggestion = after.waiting.accountSuggestions.firstOrNull { it.first == id || it.second == id },
            )
        }.sortedWith(compareBy({ it.name }, { it.account }))
}

internal fun statementAccounts(
    involved: Set<SourceKey>,
    before: Snapshot,
    after: Snapshot,
): List<AccountBalances> {
    val accounts =
        listOf(before, after)
            .flatMap { snapshot ->
                val keys = snapshot.keysById()
                snapshot.payments.accounts
                    .filter { it.statement && keys[it.source] in involved }
                    .map { it.account }
            }.distinct()
            .filter { it in after.accounts }
    if (accounts.isEmpty()) return emptyList()
    return accounts
        .map { id ->
            AccountBalances(
                id,
                after.accounts.getValue(id),
                accountBalances(id, before, after),
                before.checks[id].orEmpty(),
                after.checks[id].orEmpty(),
            )
        }.sortedWith(compareBy({ it.name }, { it.account }))
}
