package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** Preserves amount corrections for review before removing a line that a new reading dropped. */
suspend fun MoneyManagerDatabase.dropCorrectedLine(
    lineId: Long,
    changeId: Long,
    snapshot: String,
) {
    this.transaction {
        for (correction in decisionsQueries.amountCorrectionsForLine(lineId).awaitAsList()) {
            decisionsQueries.saveUnpairedDecision(correction.decision_id, changeId, snapshot)
            decisionsQueries.clearAmountTarget(correction.decision_id)
            decisionsQueries.clearRecordTarget(correction.decision_id)
        }
        decisionsQueries.deleteCorrectedLine(lineId)
        ledgerQueries.renewMark()
    }
}
