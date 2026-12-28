package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.sql.schema.records.Record_line
import com.moneymanager.database.sql.schema.records.Transaction_record
import com.moneymanager.database.writer.write
import com.moneymanager.observationmatcher.ChosenFact

/**
 * Removing a source keeps its decisions where it can (history.md, "Decisions"). One about a line moves to another live
 * line of the same leg, and one about a record to another live record of the same transaction, as a new decision in the
 * removing change. A chosen record moves only to one that gives the same value. Otherwise the decision stays with the
 * removed record, and applies again if the source is restored.
 */
internal suspend fun LedgerDatabase.keepDecisionsOf(
    source: Long,
    change: Long,
) {
    val decisionsReads = read.decisionsQueries
    val decisionsWrites = write.decisionsQueries
    for (amount in decisionsReads.amountsInForce().awaitAsList()) {
        val other = this.amountTarget(amount.record_line_id, source, sameAmount = false) ?: continue
        decisionsWrites.correctAmount(carriedDecision(change, other.record_id, amount.decision_id), other.id, amount.amount)
    }
    for (use in decisionsReads.useLinesInForce().awaitAsList()) {
        val other = this.choiceTarget(use.record_line_id, use.fact, source) ?: continue
        decisionsWrites.useLine(carriedDecision(change, other.record_id, use.decision_id), other.id, use.fact)
    }
    for (decided in read.reconciliationQueries.lineAccountsInForce().awaitAsList()) {
        val other = this.amountTarget(decided.record_line_id, source, sameAmount = false) ?: continue
        write.reconciliationQueries
            .chooseLineAccount(carriedDecision(change, other.record_id, decided.decision_id), other.id, decided.account_id)
    }
    for (decided in decisionsReads.lineAssetsInForce().awaitAsList()) {
        val other = this.amountTarget(decided.record_line_id, source, sameAmount = false) ?: continue
        decisionsWrites.correctAsset(carriedDecision(change, other.record_id, decided.decision_id), other.id, decided.asset_id)
    }
    for (decided in decisionsReads.exchangesInForce().awaitAsList()) {
        val other = this.amountTarget(decided.record_line_id, source, sameAmount = false) ?: continue
        decisionsWrites.markExchanged(carriedDecision(change, other.record_id, decided.decision_id), other.id)
    }
    keepRecordDecisions(source, change)
}

/** Another live line of the same leg, for a decision about a line of the removed source. */
private suspend fun LedgerDatabase.amountTarget(
    lineId: Long,
    source: Long,
    sameAmount: Boolean,
): Record_line? {
    val line =
        this.read.ledgerQueries
            .lineById(lineId)
            .awaitAsOne()
    if (line.source_id != source) return null
    return this.sameLeg(line).firstOrNull {
        this.live(it.source_id, source) && (!sameAmount || BigDecimal(it.amount).compareTo(BigDecimal(line.amount)) == 0)
    }
}

/** A live record of the same transaction that gives the value the removed source's chosen record gave. */
private suspend fun LedgerDatabase.choiceTarget(
    lineId: Long,
    fact: String,
    source: Long,
): Record_line? {
    if (fact == ChosenFact.AMOUNT.name) return amountTarget(lineId, source, sameAmount = true)
    val line =
        this.read.ledgerQueries
            .lineById(lineId)
            .awaitAsOne()
    if (line.source_id != source) return null
    val gives =
        this.chosenValue(
            this.read.ledgerQueries
                .recordById(line.record_id)
                .awaitAsOne(),
            fact,
        )
    val record =
        this.sameTransaction(line.record_id).firstOrNull {
            this.live(it.source_id, source) && this.chosenValue(it, fact) == gives
        } ?: return null
    return this.read.ledgerQueries
        .recordLines(record.id)
        .awaitAsList()
        .firstOrNull()
}

private suspend fun LedgerDatabase.keepRecordDecisions(
    source: Long,
    change: Long,
) {
    val decisionsReads = read.decisionsQueries
    val decisionsWrites = write.decisionsQueries

    suspend fun moved(record: Long): Long? {
        if (decisionsReads.recordSource(record).awaitAsOne() != source) return null
        return this.sameTransaction(record).firstOrNull { this.live(it.source_id, source) }?.id
    }
    for (decided in decisionsReads.timestampsInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            decisionsWrites.correctTimestamp(carriedDecision(change, it, decided.decision_id), decided.timestamp, decided.date_only)
        }
    }
    for (decided in decisionsReads.descriptionsInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            decisionsWrites.correctDescription(carriedDecision(change, it, decided.decision_id), decided.description)
        }
    }
    for (decided in decisionsReads.voidsInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            decisionsWrites.insertVoidDecision(carriedDecision(change, it, decided.decision_id), decided.reason)
        }
    }
    for (decided in decisionsReads.happenedInForce().awaitAsList()) {
        moved(decided.record_id)?.let { decisionsWrites.insertHappenedDecision(carriedDecision(change, it, decided.decision_id)) }
    }
    for (decided in decisionsReads.differencesUnknownInForce().awaitAsList()) {
        moved(decided.record_id)?.let { decisionsWrites.differenceUnknown(carriedDecision(change, it, decided.decision_id)) }
    }
    for (decided in decisionsReads.attributesDecidedInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            write.attributesQueries
                .setAttributeDecision(carriedDecision(change, it, decided.decision_id), decided.attribute_name_id, decided.decided_value)
        }
    }
    for (decided in decisionsReads.attributesRemovedInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            write.attributesQueries.removeAttributeDecision(carriedDecision(change, it, decided.decision_id), decided.attribute_name_id)
        }
    }
    for (decided in decisionsReads.categoriesDecidedInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            write.categoriesQueries.categoryDecision(carriedDecision(change, it, decided.decision_id), decided.category_id)
        }
    }
    for (decided in decisionsReads.noCategoriesInForce().awaitAsList()) {
        moved(decided.record_id)?.let { write.categoriesQueries.categoryNoneDecision(carriedDecision(change, it, decided.decision_id)) }
    }
    for (decided in read.reconciliationQueries.noPayslipsInForce().awaitAsList()) {
        moved(decided.record_id)?.let {
            write.reconciliationQueries
                .sayNoPayslip(carriedDecision(change, it, decided.decision_id), decided.first_date, decided.last_date)
        }
    }
    for (decided in decisionsReads.sameEventsInForce().awaitAsList()) {
        val record = moved(decided.record_id) ?: continue
        if (record !=
            decided.other_record_id
        ) {
            decisionsWrites.decideSameEvent(carriedDecision(change, record, decided.decision_id), decided.other_record_id, decided.same)
        }
    }
}

/** A new decision for [record] that carries over [of], which undoing the change that made that one takes back too. */
private suspend fun LedgerDatabase.carriedDecision(
    change: Long,
    record: Long,
    of: Long,
): Long {
    val decision = newDecision(change, record)
    write.historyQueries.saveCarried(decision, of)
    return decision
}

private suspend fun LedgerDatabase.live(
    candidate: Long,
    removing: Long,
): Boolean =
    candidate != removing &&
        !this.read.sourceLifecycleQueries
            .isSourceRemoved(candidate)
            .awaitAsOne()

/** The other lines that support the leg this line supports. */
private suspend fun LedgerDatabase.sameLeg(line: Record_line): List<Record_line> {
    val leg =
        this.read.ledgerQueries
            .lineMatchLeg(line.id)
            .awaitAsOneOrNull() ?: return emptyList()
    return this.read.ledgerQueries
        .legLines(leg)
        .awaitAsList()
        .filter { it.id != line.id }
        .map {
            this.read.ledgerQueries
                .lineById(it.id)
                .awaitAsOne()
        }
}

/** The other records of the transaction this record is in. */
private suspend fun LedgerDatabase.sameTransaction(record: Long): List<Transaction_record> {
    val transaction =
        this.read.ledgerQueries
            .recordTransaction(record)
            .awaitAsOneOrNull() ?: return emptyList()
    return this.read.ledgerQueries
        .transactionRecords(transaction)
        .awaitAsList()
        .filter { it.id != record }
}

/** What a record says about a fact a person can choose it for. */
private suspend fun LedgerDatabase.chosenValue(
    record: Transaction_record,
    fact: String,
): String? =
    when (ChosenFact.valueOf(fact)) {
        ChosenFact.DATE -> {
            record.event_date
        }

        ChosenFact.DESCRIPTION -> {
            record.description
        }

        ChosenFact.VOID -> {
            this.read.ledgerQueries
                .recordVoidReason(record.id)
                .awaitAsOneOrNull()
        }

        ChosenFact.AMOUNT -> {
            error("An amount is chosen by line")
        }
    }
