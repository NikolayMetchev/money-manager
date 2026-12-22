package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.preserveTransactionVersion
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp
import kotlinx.datetime.LocalDate

/**
 * Corrects the amounts of lines, one decision for each, in one change. Both sides of a payment are one edit, so the
 * transaction must still add up: if it doesn't, nothing is saved.
 */
suspend fun MoneyManagerDatabase.correctAmounts(
    amounts: Map<Long, BigDecimal>,
    at: ChangeStamp,
): List<Long> {
    require(amounts.isNotEmpty()) { "A correction needs a line" }
    return decide(at, amounts.keys.map { lineRecord(it) }) { change ->
        amounts.map { [line, amount] ->
            newDecision(change, lineRecord(line)).also { decisionsQueries.correctAmount(it, line, amount.toLedgerUnits()) }
        }
    }
}

/** Corrects the date of a record's event. */
suspend fun MoneyManagerDatabase.correctDate(
    record: Long,
    date: LocalDate,
    at: ChangeStamp,
): Long =
    decide(at, listOf(record)) { change ->
        newDecision(change, record).also { decisionsQueries.correctTimestamp(it, timestampOf(date)) }
    }

/** Corrects the description of a record's event. */
suspend fun MoneyManagerDatabase.correctDescription(
    record: Long,
    description: String,
    at: ChangeStamp,
): Long {
    require(description.isNotBlank()) { "A description can't be blank" }
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { decisionsQueries.correctDescription(it, description) }
    }
}

/**
 * Believes this record for one fact, even if a newer record says otherwise. Nothing is copied: the decision points at the
 * record's first line, and holds for every leg the record supports.
 */
suspend fun MoneyManagerDatabase.believe(
    record: Long,
    fact: ChosenFact,
    at: ChangeStamp,
): Long {
    val line =
        ledgerQueries
            .recordLines(record)
            .awaitAsList()
            .first()
            .id
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { decisionsQueries.useLine(it, line, fact.name) }
    }
}

/** Says that two records are the same event (joining them), or are not (taking them apart). */
suspend fun MoneyManagerDatabase.decideSameEvent(
    record: Long,
    other: Long,
    same: Boolean,
    at: ChangeStamp,
): Long {
    require(record != other) { "A record is always the same event as itself" }
    return decide(at, listOf(record, other)) { change ->
        newDecision(change, record).also { decisionsQueries.decideSameEvent(it, other, if (same) 1L else 0L) }
    }
}

/** Says that a record's event did not happen, or should not count. Its transaction is shown and never counted. */
suspend fun MoneyManagerDatabase.voidRecord(
    record: Long,
    reason: String,
    at: ChangeStamp,
): Long {
    require(reason.isNotBlank()) { "A void decision needs a reason" }
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { decisionsQueries.insertVoidDecision(it, reason) }
    }
}

/** Undoes a decision. The sources are believed again. */
suspend fun MoneyManagerDatabase.withdrawDecision(
    decision: Long,
    at: ChangeStamp,
) {
    this.transaction {
        require(decisionsQueries.decisionInForce(decision).awaitAsOne()) { "Decision $decision is not in force" }
        val change = newChange(at)
        preserveShown(decisionsQueries.decisionRecords(decision).awaitAsList(), change)
        decisionsQueries.withdrawDecision(decision, change)
        entityDecisionHistory(decision, change, "REMOVED")
        refreshAccountRecognition(change)
        refreshAssetRecognition(change)
        settle(change)
    }
}

private suspend fun MoneyManagerDatabase.lineRecord(line: Long): Long = this.decisionsQueries.lineRecord(line).awaitAsOne()

internal suspend fun MoneyManagerDatabase.newDecision(
    change: Long,
    record: Long,
): Long {
    this.decisionsQueries.insertDecision(change)
    val decision = this.ledgerQueries.lastId().awaitAsOne()
    this.decisionsQueries.insertRecordTarget(decision, record)
    return decision
}

/**
 * Records a person's decisions as one change and works everything out again. The records it is about must still be
 * counted afterwards, and not set aside because their sides no longer agree: otherwise nothing is saved.
 */
internal suspend fun <T> MoneyManagerDatabase.decide(
    at: ChangeStamp,
    about: List<Long>,
    write: suspend (Long) -> T,
): T =
    this.transactionWithResult {
        val change = newChange(at)
        preserveShown(about, change)
        val result = write(change)
        settle(change, about)
        result
    }

/**
 * Keeps how the transactions of [records] are shown before a decision about them. A category or a refund is no part of what a
 * rebuild compares, and shows on the refunds of a purchase and on the purchase of a refund too.
 */
private suspend fun MoneyManagerDatabase.preserveShown(
    records: List<Long>,
    change: Long,
) {
    for (transaction in records.mapNotNull { this.ledgerQueries.recordTransaction(it).awaitAsOneOrNull() }.distinct()) {
        val refunds = this.categoriesQueries.refundTransactions(transaction).awaitAsList()
        val purchase =
            this.categoriesQueries
                .purchaseTransaction(transaction)
                .awaitAsOneOrNull()
                ?.purchase_id
        for (shown in listOfNotNull(transaction, purchase) + refunds) this.preserveTransactionVersion(shown, change)
    }
}
