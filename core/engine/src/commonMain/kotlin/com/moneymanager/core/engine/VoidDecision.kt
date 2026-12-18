package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlin.time.Instant

suspend fun MoneyManagerDatabase.voidRecord(
    record: Long,
    reason: String,
    at: Instant,
) {
    require(reason.isNotBlank()) { "A void decision needs a reason" }
    this.transaction {
        val decisions = decisionsQueries
        val source = decisions.recordSource(record).awaitAsOne()
        ledgerQueries.insertChange(at.toString())
        val change = ledgerQueries.lastId().awaitAsOne()
        decisions.insertDecision(change)
        val decision = ledgerQueries.lastId().awaitAsOne()
        decisions.insertRecordTarget(decision, record)
        decisions.insertVoidDecision(decision, reason)
        decisions.linkDecisionSource(decision, source)
        replaceConclusions(checkTransactions(match(recordsForMatching()).map(::conclude)), change)
        ledgerQueries.renewMark()
    }
}
