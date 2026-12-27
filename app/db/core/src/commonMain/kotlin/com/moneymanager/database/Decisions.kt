package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull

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

/** A decision that lost its target and waits for a person: the change that made it, and the one that lost its target. */
data class UnpairedDecision(
    val decision: Long,
    val made: Long,
    val lost: Long,
    val content: LostDecision,
)

/** Every decision that lost its target and hasn't been withdrawn. */
suspend fun LedgerDatabase.unpairedDecisions(): List<UnpairedDecision> =
    read.decisionsQueries.openUnpairedDecisions().awaitAsList().map {
        UnpairedDecision(it.decision_id, it.made, it.lost, snapshotJson.decodeFromString<LostDecision>(it.content))
    }

suspend fun LedgerDatabase.unpairedDecision(decision: Long): UnpairedDecision? =
    read.decisionsQueries.unpairedDecision(decision).awaitAsOneOrNull()?.let {
        UnpairedDecision(it.decision_id, it.made, it.lost, snapshotJson.decodeFromString<LostDecision>(it.content))
    }

/** What was kept of a lost decision, so that it can be kept again. */
fun lostDecisionOf(content: String): LostDecision = snapshotJson.decodeFromString<LostDecision>(content)

/** A kept version of a transaction, read back. */
fun transactionVersionOf(content: String): TransactionVersion = snapshotJson.decodeFromString<TransactionVersion>(content)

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

private suspend fun LedgerDatabase.transactionAsItIs(transaction: Long): TransactionVersion {
    val ledger = read.ledgerQueries
    val records = ledger.transactionRecords(transaction).awaitAsList()
    val legs = ledger.transactionLegs(transaction).awaitAsList()
    val lines = ledger.transactionRecordLines(transaction).awaitAsList()
    val purchase = purchaseOf(transaction)
    val category = categoryShown(transaction, purchase)
    val categoryNames =
        category?.let {
            read.categoriesQueries
                .categoryAncestors(it)
                .awaitAsList()
                .map { ancestor -> ancestor.name }
                .asReversed()
        }
    val refunds = refundsOf(transaction)
    val shownAttributes = read.attributesQueries.transactionAttributes(transaction).awaitAsList()
    val attributes = records.associate { it.id to read.attributesQueries.attributesForRecord(it.id).awaitAsList() }
    val evidence = lines.associate { it.id to ledger.lineMatchLeg(it.id).awaitAsOneOrNull() }
    val stored = ledger.transaction(transaction).awaitAsOne()
    val parts = ledger.subLegs(transaction).awaitAsList().groupBy({ it.leg_id }, { PartSnapshot(it.description, amountOf(it.amount)) })
    val workedOut = ledger.workedOutLegs(transaction).awaitAsList().associate { it.leg_id to it.explanation }
    return TransactionVersion(
        date = stored.event_date,
        time = stored.timestamp.takeIf { stored.date_only == 0L },
        description = stored.description,
        void = stored.void_reason,
        category = categoryNames,
        refundOf = purchase,
        refunds = refunds,
        // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
        attributes = shownAttributes.map { AttributeSnapshot(it.type, it.value_) },
        records =
            records.map { record ->
                RecordSnapshot(
                    record.id,
                    record.source_id,
                    record.event_date,
                    record.description,
                    // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
                    attributes.getValue(record.id).map { AttributeSnapshot(it.name, it.value_) },
                )
            },
        legs =
            legs.map {
                val time = it.timestamp.takeIf { _ -> it.date_only == 0L }
                LegSnapshot(
                    it.id,
                    it.account,
                    it.asset,
                    it.amount,
                    it.event_date,
                    time,
                    parts[it.id].orEmpty(),
                    workedOut[it.id],
                    it.account_id,
                )
            },
        lines = lines.map { LineSnapshot(it.id, it.record_id, it.standing, it.account, it.asset, it.amount, evidence[it.id]) },
    )
}

/** Parts are stored in units of 10^-18. */
private fun amountOf(units: String): String {
    val digits = units.removePrefix("-").padStart(UNIT_DECIMALS + 1, '0')
    val amount = digits.dropLast(UNIT_DECIMALS) + "." + digits.takeLast(UNIT_DECIMALS)
    return (if (units.startsWith('-')) "-" else "") + withoutEndingZeros(amount)
}

private const val UNIT_DECIMALS = 18

/** The states that are kept of a transaction, for its history. */
suspend fun LedgerDatabase.transactionVersions(transaction: Long): TransactionVersions =
    this.transactionWithResult {
        TransactionVersions(
            read.queriesQueries.transactionChanges(transaction).awaitAsList().map {
                VersionKept(it.change, snapshotJson.decodeFromString<TransactionVersion>(it.before))
            },
            if (read.ledgerQueries.transaction(transaction).awaitAsOneOrNull() == null) null else transactionAsItIs(transaction),
        )
    }
