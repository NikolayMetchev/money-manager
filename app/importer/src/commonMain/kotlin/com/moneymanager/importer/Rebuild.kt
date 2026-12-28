package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.preserveTransactionVersion
import com.moneymanager.observationmatcher.Moment
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.SubLine
import com.moneymanager.observationmatcher.fromLedgerUnits
import com.moneymanager.observationmatcher.toLedgerUnits
import com.moneymanager.tasks.stepOf

internal suspend fun LedgerDatabase.matchedRecordSets(): Map<Set<Long>, Long> =
    read.ledgerQueries
        .matchedRecords()
        .awaitAsList()
        .groupBy { it.transaction_id }
        .map { [transaction, matched] -> matched.map { it.record_id }.toSet() to transaction }
        .toMap()

/**
 * Which stored transaction each conclusion keeps, as history.md, "What happens to ids", describes: a transaction stays with
 * the conclusion holding its oldest surviving record, and of two that turn out to be one, the older stays.
 */
internal fun keptIds(
    conclusions: List<Conclusion>,
    existing: Map<Set<Long>, Long>,
): Map<Int, Long> {
    val conclusionOf = conclusions.flatMapIndexed { index, conclusion -> conclusion.records.map { it.id to index } }.toMap()
    return existing
        .mapNotNull { [records, transaction] -> records.sorted().firstNotNullOfOrNull(conclusionOf::get)?.let { it to transaction } }
        .groupBy({ it.first }, { it.second })
        .mapValues { [_, transactions] -> transactions.min() }
}

internal suspend fun LedgerDatabase.replaceConclusions(
    workedOut: List<Conclusion>,
    change: Long,
    previousSets: Map<Set<Long>, Long>? = null,
    changedTransactions: Set<Long> = emptySet(),
) {
    val conclusions = this.openFeeAccounts(workedOut, change)
    val reads = read.ledgerQueries
    val writes = write.ledgerQueries
    val existing = previousSets ?: this.matchedRecordSets()
    val kept = keptIds(conclusions, existing)
    val recordsOf = existing.entries.associate { [records, transaction] -> transaction to records }
    val rewritten = linkedSetOf<Int>()
    val reported = requestChange()?.rewritten
    for ([index, conclusion] in conclusions.withIndex()) {
        stepOf("Comparing with what is saved", index, conclusions.size)
        val transaction = kept[index] ?: continue
        if (transaction in changedTransactions || !this.unchanged(transaction, recordsOf.getValue(transaction), conclusion)) {
            reported?.remember(this, transaction)
            if (transaction !in changedTransactions) this.preserveTransactionVersion(transaction, change)
            rewritten += index
        }
    }
    for (transaction in existing.values - kept.values.toSet()) {
        reported?.remember(this, transaction)
        if (transaction !in changedTransactions) this.preserveTransactionVersion(transaction, change)
        writes.deleteTransaction(transaction)
        this.write.decisionsQueries.forgetTransactionMade(transaction, change)
    }
    for (index in rewritten) {
        val transaction = kept.getValue(index)
        writes.deleteTransactionLegs(transaction)
        writes.unmatchTransaction(transaction)
        writes.clearVoidTransaction(transaction)
    }
    for ([index, conclusion] in conclusions.withIndex()) {
        stepOf("Writing transactions", index, conclusions.size)
        val keptId = kept[index]
        if (keptId != null && index !in rewritten) continue
        val transaction =
            if (keptId != null) {
                val time = conclusion.time
                writes.updateTransaction(time.date, time.timestamp, time.dateOnly, conclusion.description, keptId)
                keptId
            } else {
                val time = conclusion.time
                writes.insertTransaction(time.date, time.timestamp, time.dateOnly, conclusion.description)
                reads.lastId().awaitAsOne().also { this.write.decisionsQueries.saveTransactionMade(it, change) }
            }
        if (keptId == null) reported?.made(transaction)
        this.writeConclusion(transaction, conclusion)
    }
}

internal suspend fun LedgerDatabase.unchanged(
    transaction: Long,
    records: Set<Long>,
    conclusion: Conclusion,
): Boolean {
    if (records != conclusion.records.map { it.id }.toSet()) return false
    val stored =
        this.read.ledgerQueries
            .transaction(transaction)
            .awaitAsOne()
    val time = conclusion.time
    if (Stored(stored.event_date, stored.timestamp, stored.date_only) != time.stored() ||
        stored.description != conclusion.description ||
        stored.void_reason != conclusion.void
    ) {
        return false
    }
    val old =
        this.read.ledgerQueries
            .transactionLegsWithAccounts(transaction)
            .awaitAsList()
            .map {
                val movement = Movement(it.account, it.asset, BigDecimal(it.amount), accountId = it.account_id, assetId = it.asset_id)
                Triple(it.id, movement, Stored(it.event_date, it.timestamp, it.date_only))
            }
    val parts =
        this.read.ledgerQueries
            .subLegs(transaction)
            .awaitAsList()
            .groupBy({ it.leg_id }, { SubLine(it.description, fromLedgerUnits(it.amount)).said() })
    return old.map { [id, movement, at] -> Triple(movement, at, parts[id].orEmpty()) }.groupingBy { it }.eachCount() ==
        conclusion.legs
            .zip(conclusion.legTimes) { leg, at -> Triple(leg.movement, at.stored(), leg.subLines.map { it.said() }) }
            .groupingBy { it }
            .eachCount()
}

private suspend fun LedgerDatabase.writeConclusion(
    transaction: Long,
    conclusion: Conclusion,
) {
    val reads = read.ledgerQueries
    val writes = write.ledgerQueries
    conclusion.records.forEach { writes.matchRecord(it.id, transaction) }
    conclusion.void?.let { writes.voidTransaction(transaction, it) }
    val matched = mutableSetOf<Long>()
    for ([leg, time] in conclusion.legs.zip(conclusion.legTimes)) {
        val movement = leg.movement
        writes.insertLeg(
            transaction,
            movement.account,
            movement.asset,
            movement.amount.toString(),
            time.date,
            time.timestamp,
            time.dateOnly,
        )
        val legId = reads.lastId().awaitAsOne()
        movement.accountId?.let { write.entitiesQueries.saveLegAccount(legId, it) }
        movement.assetId?.let { write.assetsQueries.saveLegAsset(legId, it) }
        leg.lines.filter { matched.add(it.id) }.forEach { writes.matchLine(it.id, legId) }
        leg.subLines.forEachIndexed { position, sub ->
            writes.insertSubLeg(legId, position.toLong(), sub.description, sub.amount.toLedgerUnits())
        }
        leg.workedOut?.let { writes.saveWorkedOut(legId, it) }
    }
}

/** A time as the database holds it. */
private data class Stored(
    val date: String,
    val timestamp: Long,
    val dateOnly: Long,
)

private fun Moment.stored() = Stored(date, timestamp, dateOnly)

/** What a part says, to tell whether the parts of an amount are still the same. */
private fun SubLine.said(): Pair<String, String> = description to amount.toLedgerUnits()
