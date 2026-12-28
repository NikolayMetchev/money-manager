package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.CellSnapshot
import com.moneymanager.database.DecidedDetail
import com.moneymanager.database.DecisionKind
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LostDecision
import com.moneymanager.database.LostLine
import com.moneymanager.database.LostRecord
import com.moneymanager.database.RecordContext
import com.moneymanager.database.RowSnapshot
import com.moneymanager.database.TransactionVersion
import com.moneymanager.database.snapshotJson
import com.moneymanager.database.transactionAsItIs
import com.moneymanager.database.writer.write

/** Preserves each affected decision before a new reading drops its line. */
suspend fun LedgerDatabase.dropCorrectedLine(
    lineId: Long,
    changeId: Long,
    context: RecordContext,
) {
    this.transaction {
        val decisionsReads = read.decisionsQueries
        val decisionsWrites = write.decisionsQueries
        for (decision in decisionsReads
            .lineDecisionDetails(lineId)
            .awaitAsList()
            .map { it.decision_id }
            .distinct()) {
            loseDecision(decision, changeId, context)
        }
        decisionsWrites.deleteCorrectedLine(lineId)
        write.ledgerQueries.renewMark()
    }
}

/** Keeps a decision about a record that a new reading no longer has, with all that it said. */
suspend fun LedgerDatabase.saveUnpairedRecordDecision(
    decision: Long,
    change: Long,
    record: RecordContext,
) {
    this.transaction { loseDecision(decision, change, record) }
}

/**
 * Moves all that [decision] says, and both ends of what it links, into what is kept for a person. Its rows that refer to live
 * data go. A decision that lost its target already stays as it was kept then.
 */
private suspend fun LedgerDatabase.loseDecision(
    decision: Long,
    change: Long,
    context: RecordContext,
) {
    val decisionsReads = read.decisionsQueries
    val decisionsWrites = write.decisionsQueries
    val target = decisionsReads.decisionTarget(decision).awaitAsOneOrNull() ?: context.recordId
    val details = decisionsReads.decisionDetails(decision).awaitAsList()
    val line = details.firstOrNull { DecisionKind.valueOf(it.kind) in LINE_KINDS }?.target
    val other =
        details
            .firstOrNull { DecisionKind.valueOf(it.kind) in LINK_KINDS }
            ?.let { lostRecord(it.target, context) }
    val about = lostRecord(target, context)
    decisionsWrites.linkDecisionSource(decision, about.source)
    other?.let { decisionsWrites.linkDecisionSource(decision, it.source) }
    val content =
        LostDecision(
            record = about.record,
            source = about.source,
            lines = about.lines,
            line = line,
            decided = details.map { DecidedDetail(DecisionKind.valueOf(it.kind), it.detail, it.name) },
            other = other,
            sources = decisionsReads.decisionSources(decision).awaitAsList(),
        )
    decisionsWrites.saveUnpairedDecision(decision, change, snapshotJson.encodeToString(content))
    decisionsWrites.clearAmountTarget(decision)
    decisionsWrites.clearAccountTarget(decision)
    decisionsWrites.clearAssetTarget(decision)
    decisionsWrites.clearExchangedTarget(decision)
    decisionsWrites.clearUseLineTarget(decision)
    decisionsWrites.clearSameEventTarget(decision)
    decisionsWrites.clearRefundTarget(decision)
    decisionsWrites.clearGapAnswerTarget(decision)
    decisionsWrites.clearRecordTarget(decision)
}

/** A record as it is now, or as [context] says it was, if that is about it. */
private suspend fun LedgerDatabase.lostRecord(
    record: Long,
    context: RecordContext,
): LostRecord {
    val ledger = read.ledgerQueries
    val stored = ledger.recordById(record).awaitAsOne()
    val shown =
        context.takeIf { it.recordId == record }
            ?: RecordContext(record, stored.event_date, stored.description, emptyList())
    val lines =
        ledger.recordLines(record).awaitAsList().map { line ->
            LostLine(
                line.id,
                line.account,
                line.asset,
                line.amount,
                line.standing,
                // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
                ledger.lineRows(line.id).awaitAsList().map { RowSnapshot(it.sheet, it.row_number) },
                ledger.lineCells(line.id).awaitAsList().map { CellSnapshot(it.sheet, it.row_number, it.column_number) },
            )
        }
    return LostRecord(shown, stored.source_id, lines)
}

private val LINE_KINDS = setOf(DecisionKind.AMOUNT, DecisionKind.ACCOUNT, DecisionKind.ASSET, DecisionKind.EXCHANGED, DecisionKind.USE_LINE)

/** The kinds that name a second record. */
private val LINK_KINDS = setOf(DecisionKind.ANSWER, DecisionKind.SAME_EVENT, DecisionKind.REFUND)

/** Erasure retains decision withdrawals and removes their source-specific details and snapshots. */
suspend fun LedgerDatabase.eraseSourceWithHistory(
    source: Long,
    change: Long,
) {
    this.transaction {
        write.decisionsQueries.withdrawSourceDecisions(change, source)
        write.historyQueries.countErasedSource(source)
        write.historyQueries.countErasure(change)
        write.sourceLifecycleQueries.eraseSourceFactHistory(source)
        write.sourceLifecycleQueries.unlinkSourceHistory(source)
        write.sourceLifecycleQueries.eraseSource(source)
        write.ordersQueries.removeEmptyOrders()
        write.ledgerQueries.renewMark()
    }
}

/**
 * Keeps the state that actually existed before this change alters the transaction. One that the change made itself was
 * nothing before it, and only the first state is the one before.
 */
suspend fun LedgerDatabase.preserveTransactionVersion(
    transaction: Long,
    change: Long,
) {
    if (this.read.decisionsQueries
            .transactionBeforeKnown(transaction, change)
            .awaitAsOne()
    ) {
        return
    }
    val content = this.transactionAsItIs(transaction)
    write.decisionsQueries.saveTransactionVersion(transaction, change, snapshotJson.encodeToString(content))
    for (source in content.records.map { it.sourceId }.distinct()) {
        write.decisionsQueries.linkTransactionVersionSource(transaction, change, source)
    }
}

/**
 * Only a real difference is kept: forgets what this change kept of transactions that it left as they were. Also notes the
 * accounts that the others have, before and after, so that History can be filtered by account.
 */
suspend fun LedgerDatabase.dropUnalteredVersions(change: Long) {
    for (version in this.read.decisionsQueries
        .versionsInChange(change)
        .awaitAsList()) {
        val before = snapshotJson.decodeFromString<TransactionVersion>(version.content)
        if (before.says() == this.transactionAsItIs(version.transaction_id).says()) {
            write.decisionsQueries.dropTransactionVersion(version.transaction_id, change)
        } else {
            for (account in before.legs.mapNotNull { it.accountId }.distinct()) write.historyQueries.saveChangeAccount(change, account)
        }
    }
    write.historyQueries.saveAccountsAfter(change)
}
