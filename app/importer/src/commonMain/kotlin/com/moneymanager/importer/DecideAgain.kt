package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.DecisionKind
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp

/**
 * Makes a new decision that says all that the withdrawn [decision] said, about the same things: what undoing a change took
 * back is done again.
 */
suspend fun LedgerDatabase.decideAgain(
    decision: Long,
    at: ChangeStamp,
): Long =
    this.transactionWithResult {
        require(
            read.historyQueries
                .decisionSettles(decision)
                .awaitAsList()
                .isNotEmpty(),
        ) { "What was decided is gone" }
        require(!read.decisionsQueries.decisionInForce(decision).awaitAsOne()) { "Decision $decision is still in force" }
        val records = read.decisionsQueries.decisionRecords(decision).awaitAsList()
        checkStillPossible(decision)
        val change = newChange(at)
        preserveShown(records, change)
        write.decisionsQueries.insertDecision(change)
        val copy = read.ledgerQueries.lastId().awaitAsOne()
        write.historyQueries.copyDecision(copy, decision)
        write.historyQueries.saveCarriedAgain(copy, decision)
        if (decisionOnlyShows(copy) || decisionOnlyCompares(copy)) {
            keepOnlyDifferences(change)
        } else {
            entityDecisionHistory(copy, change, "ADDED")
            if (records.isEmpty()) {
                refreshAccountRecognition(change)
                refreshAssetRecognition(change)
            }
            settle(change, records)
        }
        copy
    }

/** What was possible when it was first decided may not be any longer. */
private suspend fun LedgerDatabase.checkStillPossible(decision: Long) {
    for (detail in read.decisionsQueries.decisionDetails(decision).awaitAsList()) {
        if (DecisionKind.valueOf(detail.kind) != DecisionKind.CATEGORY) continue
        requireNotNull(read.categoriesQueries.categoryById(detail.detail.toLong()).awaitAsOneOrNull()) { "The category is gone" }
    }
    val merge =
        read.decisionsQueries
            .entityDecisionFacts(decision)
            .awaitAsList()
            .singleOrNull { it.fact == "MERGED_INTO" } ?: return
    settleWaiting()
    val met = transactionsMergingWouldJoin(merge.entity_id, merge.value_.toLong())
    if (met.isNotEmpty()) throw MergeRefused(met)
}
