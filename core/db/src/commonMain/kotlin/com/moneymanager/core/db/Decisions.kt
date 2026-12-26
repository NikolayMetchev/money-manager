package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** Preserves each affected decision before a new reading drops its line. */
suspend fun MoneyManagerDatabase.dropCorrectedLine(
    lineId: Long,
    changeId: Long,
    context: RecordContext,
) {
    this.transaction {
        val ledger = ledgerQueries
        val decisions = decisionsQueries
        val line = ledger.lineById(lineId).awaitAsOne()
        val rows = ledger.lineRows(lineId).awaitAsList()
        val cells = ledger.lineCells(lineId).awaitAsList()
        for ([decisionId, details] in decisions.lineDecisionDetails(lineId).awaitAsList().groupBy { it.decision_id }) {
            decisions.linkDecisionSource(decisionId, line.source_id)
            val sources = decisions.decisionSources(decisionId).awaitAsList()
            val content =
                DroppedLine(
                    lineId = lineId,
                    recordId = line.record_id,
                    account = line.account,
                    asset = line.asset,
                    originalAmount = line.amount,
                    standing = line.standing,
                    context = context,
                    sources = sources,
                    details = details.map { DetailSnapshot(it.kind, it.detail) },
                    rows = rows.map { RowSnapshot(it.sheet, it.row_number) },
                    cells = cells.map { CellSnapshot(it.sheet, it.row_number, it.column_number) },
                )
            decisions.saveUnpairedDecision(decisionId, changeId, snapshotJson.encodeToString(content))
            decisions.clearAmountTarget(decisionId)
            decisions.clearAccountTarget(decisionId)
            decisions.clearAssetTarget(decisionId)
            decisions.clearExchangedTarget(decisionId)
            decisions.clearUseLineTarget(decisionId)
            decisions.clearRecordTarget(decisionId)
        }
        decisions.deleteCorrectedLine(lineId)
        ledger.renewMark()
    }
}

/** Erasure retains decision withdrawals and removes their source-specific details and snapshots. */
suspend fun MoneyManagerDatabase.eraseSourceWithHistory(
    source: Long,
    change: Long,
) {
    this.transaction {
        decisionsQueries.withdrawSourceDecisions(change, source)
        sourceLifecycleQueries.unlinkSourceHistory(source)
        sourceLifecycleQueries.eraseSource(source)
        ordersQueries.removeEmptyOrders()
        ledgerQueries.renewMark()
    }
}

/**
 * Keeps the state that actually existed before this change alters the transaction. One that the change made itself was
 * nothing before it, and only the first state is the one before.
 */
suspend fun MoneyManagerDatabase.preserveTransactionVersion(
    transaction: Long,
    change: Long,
) {
    if (this.decisionsQueries.transactionBeforeKnown(transaction, change).awaitAsOne()) return
    val content = this.transactionAsItIs(transaction)
    decisionsQueries.saveTransactionVersion(transaction, change, snapshotJson.encodeToString(content))
    for (source in content.records.map { it.sourceId }.distinct()) {
        decisionsQueries.linkTransactionVersionSource(transaction, change, source)
    }
}

/** Only a real difference is kept: forgets what this change kept of transactions that it left as they were. */
suspend fun MoneyManagerDatabase.dropUnalteredVersions(change: Long) {
    for (version in this.decisionsQueries.versionsInChange(change).awaitAsList()) {
        val before = snapshotJson.decodeFromString<TransactionVersion>(version.content)
        if (before.says() == this.transactionAsItIs(version.transaction_id).says()) {
            decisionsQueries.dropTransactionVersion(version.transaction_id, change)
        }
    }
}

private suspend fun MoneyManagerDatabase.transactionAsItIs(transaction: Long): TransactionVersion {
    val ledger = this.ledgerQueries
    val records = ledger.transactionRecords(transaction).awaitAsList()
    val legs = ledger.transactionLegs(transaction).awaitAsList()
    val lines = ledger.transactionRecordLines(transaction).awaitAsList()
    val category = categoriesQueries.categoryOfTransaction(transaction).awaitAsOneOrNull()
    val categoryNames =
        category?.let {
            categoriesQueries
                .categoryAncestors(it)
                .awaitAsList()
                .map { ancestor -> ancestor.name }
                .asReversed()
        }
    val purchase = categoriesQueries.purchaseTransaction(transaction).awaitAsOneOrNull()?.purchase_id
    val refunds = categoriesQueries.refundTransactions(transaction).awaitAsList()
    val shownAttributes = attributesQueries.transactionAttributes(transaction).awaitAsList()
    val attributes = records.associate { it.id to attributesQueries.attributesForRecord(it.id).awaitAsList() }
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
        attributes = shownAttributes.map { AttributeSnapshot(it.name, it.attribute_value) },
        records =
            records.map { record ->
                RecordSnapshot(
                    record.id,
                    record.source_id,
                    record.event_date,
                    record.description,
                    attributes.getValue(record.id).map { AttributeSnapshot(it.name, it.value_) },
                )
            },
        legs =
            legs.map {
                val time = it.timestamp.takeIf { _ -> it.date_only == 0L }
                LegSnapshot(it.id, it.account, it.asset, it.amount, it.event_date, time, parts[it.id].orEmpty(), workedOut[it.id])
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

/** Keeps a decision about a record a new reading no longer has, with what the record was. */
suspend fun MoneyManagerDatabase.saveUnpairedRecordDecision(
    decision: Long,
    change: Long,
    record: RecordContext,
) {
    this.decisionsQueries.saveUnpairedDecision(decision, change, snapshotJson.encodeToString(record))
}

/** The states that are kept of a transaction, for its history. */
suspend fun MoneyManagerDatabase.transactionVersions(transaction: Long): TransactionVersions =
    this.transactionWithResult {
        TransactionVersions(
            queriesQueries.transactionChanges(transaction).awaitAsList().map {
                VersionKept(it.id, snapshotJson.decodeFromString<TransactionVersion>(it.content))
            },
            if (ledgerQueries.transaction(transaction).awaitAsOneOrNull() == null) null else transactionAsItIs(transaction),
        )
    }
