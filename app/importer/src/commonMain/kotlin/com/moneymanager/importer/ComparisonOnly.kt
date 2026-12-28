package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.DecisionKind
import com.moneymanager.database.LedgerDatabase

// What only says how a comparison lines up with ours changes no transaction, so nothing is matched again for it
// (ui/checks.md). Matching never reads an event of a comparison unless it was counted.

internal suspend fun LedgerDatabase.voidOnlyCompares(record: Long): Boolean = comparedOnly(record)

/** One side that matching doesn't read is enough: the two are never joined. */
internal suspend fun LedgerDatabase.sameEventOnlyCompares(
    record: Long,
    other: Long,
): Boolean = comparedOnly(record) || comparedOnly(other)

/** A link moves transactions only if something of the comparison was counted. */
internal suspend fun LedgerDatabase.linkOnlyCompares(comparison: String): Boolean {
    val id = read.reconciliationQueries.comparisonId(comparison).awaitAsOneOrNull() ?: return false
    return countedEvents(id).isEmpty()
}

internal suspend fun LedgerDatabase.decisionOnlyCompares(decision: Long): Boolean {
    val linked = read.reconciliationQueries.comparisonOfAccountDecision(decision).awaitAsOneOrNull()
    if (linked != null) return countedEvents(linked).isEmpty()
    val record = read.decisionsQueries.decisionTarget(decision).awaitAsOneOrNull() ?: return false
    val said =
        read.decisionsQueries
            .decisionDetails(decision)
            .awaitAsList()
            .singleOrNull() ?: return false
    return when (DecisionKind.valueOf(said.kind)) {
        DecisionKind.VOID -> voidOnlyCompares(record)
        DecisionKind.SAME_EVENT -> sameEventOnlyCompares(record, said.target)
        else -> false
    }
}

/** The events of a comparison that its sources show, worked out once for a request. */
internal suspend fun LedgerDatabase.shownEvents(comparison: Long): Set<Long> {
    val request = requestChange()
    return request?.shownEvents?.get(comparison)
        ?: comparisonState(comparison)
            .visible
            .mapTo(mutableSetOf()) { it.id }
            .also { request?.shownEvents?.put(comparison, it) }
}

private suspend fun LedgerDatabase.countedEvents(comparison: Long): Set<Long> {
    val request = requestChange()
    return request?.countedEvents?.get(comparison)
        ?: comparisonState(comparison)
            .countedRecords()
            .also { request?.countedEvents?.put(comparison, it) }
}

private suspend fun LedgerDatabase.comparedOnly(record: Long): Boolean {
    val comparison = read.reconciliationQueries.comparisonOfRecord(record).awaitAsOneOrNull() ?: return false
    return record !in countedEvents(comparison)
}
