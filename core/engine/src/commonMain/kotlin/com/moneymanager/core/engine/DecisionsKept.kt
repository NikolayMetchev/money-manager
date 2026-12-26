package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.sql.Record_line
import com.moneymanager.core.db.sql.Transaction_record

/**
 * Removing a source keeps its decisions where it can (history.md, "Decisions"). One about a line moves to another live
 * line of the same leg, and one about a record to another live record of the same transaction, as a new decision in the
 * removing change. A chosen record moves only to one that gives the same value. Otherwise the decision stays with the
 * removed record, and applies again if the source is restored.
 */
internal suspend fun MoneyManagerDatabase.keepDecisionsOf(
    source: Long,
    change: Long,
) {
    val decisions = this.decisionsQueries
    for (amount in decisions.amountsInForce().awaitAsList()) {
        val other = this.amountTarget(amount.record_line_id, source, sameAmount = false) ?: continue
        decisions.correctAmount(newDecision(change, other.record_id), other.id, amount.amount)
    }
    for (use in decisions.useLinesInForce().awaitAsList()) {
        val other = this.choiceTarget(use.record_line_id, use.fact, source) ?: continue
        decisions.useLine(newDecision(change, other.record_id), other.id, use.fact)
    }
    for (decided in reconciliationQueries.lineAccountsInForce().awaitAsList()) {
        val other = this.amountTarget(decided.record_line_id, source, sameAmount = false) ?: continue
        reconciliationQueries.chooseLineAccount(newDecision(change, other.record_id), other.id, decided.account_id)
    }
    for (decided in decisions.lineAssetsInForce().awaitAsList()) {
        val other = this.amountTarget(decided.record_line_id, source, sameAmount = false) ?: continue
        decisions.correctAsset(newDecision(change, other.record_id), other.id, decided.asset_id)
    }
    for (decided in decisions.exchangesInForce().awaitAsList()) {
        val other = this.amountTarget(decided.record_line_id, source, sameAmount = false) ?: continue
        decisions.markExchanged(newDecision(change, other.record_id), other.id)
    }
    keepRecordDecisions(source, change)
}

/** Another live line of the same leg, for a decision about a line of the removed source. */
private suspend fun MoneyManagerDatabase.amountTarget(
    lineId: Long,
    source: Long,
    sameAmount: Boolean,
): Record_line? {
    val line = this.ledgerQueries.lineById(lineId).awaitAsOne()
    if (line.source_id != source) return null
    return this.sameLeg(line).firstOrNull {
        this.live(it.source_id, source) && (!sameAmount || BigDecimal(it.amount).compareTo(BigDecimal(line.amount)) == 0)
    }
}

/** A live record of the same transaction that gives the value the removed source's chosen record gave. */
private suspend fun MoneyManagerDatabase.choiceTarget(
    lineId: Long,
    fact: String,
    source: Long,
): Record_line? {
    if (fact == ChosenFact.AMOUNT.name) return amountTarget(lineId, source, sameAmount = true)
    val line = this.ledgerQueries.lineById(lineId).awaitAsOne()
    if (line.source_id != source) return null
    val gives = this.chosenValue(this.ledgerQueries.recordById(line.record_id).awaitAsOne(), fact)
    val record =
        this.sameTransaction(line.record_id).firstOrNull {
            this.live(it.source_id, source) && this.chosenValue(it, fact) == gives
        } ?: return null
    return this.ledgerQueries
        .recordLines(record.id)
        .awaitAsList()
        .firstOrNull()
}

private suspend fun MoneyManagerDatabase.keepRecordDecisions(
    source: Long,
    change: Long,
) {
    val decisions = this.decisionsQueries

    suspend fun moved(record: Long): Long? {
        if (decisions.recordSource(record).awaitAsOne() != source) return null
        return this.sameTransaction(record).firstOrNull { this.live(it.source_id, source) }?.id
    }
    for (decided in decisions.timestampsInForce().awaitAsList()) {
        moved(decided.record_id)?.let { decisions.correctTimestamp(newDecision(change, it), decided.timestamp, decided.date_only) }
    }
    for (decided in decisions.descriptionsInForce().awaitAsList()) {
        moved(decided.record_id)?.let { decisions.correctDescription(newDecision(change, it), decided.description) }
    }
    for (decided in decisions.voidsInForce().awaitAsList()) {
        moved(decided.record_id)?.let { decisions.insertVoidDecision(newDecision(change, it), decided.reason) }
    }
    for (decided in decisions.happenedInForce().awaitAsList()) {
        moved(decided.record_id)?.let { decisions.insertHappenedDecision(newDecision(change, it)) }
    }
    for (decided in decisions.differencesUnknownInForce().awaitAsList()) {
        moved(decided.record_id)?.let { decisions.differenceUnknown(newDecision(change, it)) }
    }
    for (decided in decisions.attributesDecidedInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            attributesQueries.setAttributeDecision(newDecision(change, it), decided.attribute_name_id, decided.decided_value)
        }
    }
    for (decided in decisions.attributesRemovedInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            attributesQueries.removeAttributeDecision(newDecision(change, it), decided.attribute_name_id)
        }
    }
    for (decided in decisions.categoriesDecidedInForce().awaitAsList()) {
        moved(decided.record_id)?.let { categoriesQueries.categoryDecision(newDecision(change, it), decided.category_id) }
    }
    for (decided in decisions.noCategoriesInForce().awaitAsList()) {
        moved(decided.record_id)?.let { categoriesQueries.categoryNoneDecision(newDecision(change, it)) }
    }
    for (decided in reconciliationQueries.noPayslipsInForce().awaitAsList()) {
        moved(decided.record_id)?.let { reconciliationQueries.sayNoPayslip(newDecision(change, it), decided.first_date, decided.last_date) }
    }
    for (decided in decisions.sameEventsInForce().awaitAsList()) {
        val record = moved(decided.record_id) ?: continue
        if (record != decided.other_record_id) decisions.decideSameEvent(newDecision(change, record), decided.other_record_id, decided.same)
    }
}

private suspend fun MoneyManagerDatabase.live(
    candidate: Long,
    removing: Long,
): Boolean = candidate != removing && !this.sourceLifecycleQueries.isSourceRemoved(candidate).awaitAsOne()

/** The other lines that support the leg this line supports. */
private suspend fun MoneyManagerDatabase.sameLeg(line: Record_line): List<Record_line> {
    val leg = this.ledgerQueries.lineMatchLeg(line.id).awaitAsOneOrNull() ?: return emptyList()
    return this.ledgerQueries
        .legLines(leg)
        .awaitAsList()
        .filter { it.id != line.id }
        .map { this.ledgerQueries.lineById(it.id).awaitAsOne() }
}

/** The other records of the transaction this record is in. */
private suspend fun MoneyManagerDatabase.sameTransaction(record: Long): List<Transaction_record> {
    val transaction = this.ledgerQueries.recordTransaction(record).awaitAsOneOrNull() ?: return emptyList()
    return this.ledgerQueries
        .transactionRecords(transaction)
        .awaitAsList()
        .filter { it.id != record }
}

/** What a record says about a fact a person can choose it for. */
private suspend fun MoneyManagerDatabase.chosenValue(
    record: Transaction_record,
    fact: String,
): String? =
    when (ChosenFact.valueOf(fact)) {
        ChosenFact.DATE -> record.event_date
        ChosenFact.DESCRIPTION -> record.description
        ChosenFact.VOID -> this.ledgerQueries.recordVoidReason(record.id).awaitAsOneOrNull()
        ChosenFact.AMOUNT -> error("An amount is chosen by line")
    }
