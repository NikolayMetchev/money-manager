package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.DecisionKind
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.ChangeStamp

/**
 * Makes a new decision that says all that the withdrawn [decision] said, about the same things: what undoing a change took
 * back is done again.
 */
suspend fun MoneyManagerDatabase.decideAgain(
    decision: Long,
    at: ChangeStamp,
): Long =
    this.transactionWithResult {
        require(historyQueries.decisionSettles(decision).awaitAsList().isNotEmpty()) { "What was decided is gone" }
        require(!decisionsQueries.decisionInForce(decision).awaitAsOne()) { "Decision $decision is still in force" }
        val records = decisionsQueries.decisionRecords(decision).awaitAsList()
        checkStillPossible(decision)
        val change = newChange(at)
        preserveShown(records, change)
        decisionsQueries.insertDecision(change)
        val copy = ledgerQueries.lastId().awaitAsOne()
        historyQueries.copyDecision(copy, decision)
        historyQueries.saveCarriedAgain(copy, decision)
        if (decisionOnlyShows(copy) || decisionOnlyCompares(copy)) {
            shown(change)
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
private suspend fun MoneyManagerDatabase.checkStillPossible(decision: Long) {
    for (detail in decisionsQueries.decisionDetails(decision).awaitAsList()) {
        if (DecisionKind.valueOf(detail.kind) != DecisionKind.CATEGORY) continue
        requireNotNull(categoriesQueries.categoryById(detail.detail.toLong()).awaitAsOneOrNull()) { "The category is gone" }
    }
    val merge =
        decisionsQueries.entityDecisionFacts(decision).awaitAsList().singleOrNull { it.fact == "MERGED_INTO" } ?: return
    settleWaiting()
    val met = transactionsMergingWouldJoin(merge.entity_id, merge.value_.toLong())
    if (met.isNotEmpty()) throw MergeRefused(met)
}
