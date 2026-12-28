package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull

/** A kept version of a transaction, read back. */
fun transactionVersionOf(content: String): TransactionVersion = snapshotJson.decodeFromString<TransactionVersion>(content)

/** The transaction as it stands now, as a version of it is kept. */
suspend fun LedgerDatabase.transactionAsItIs(transaction: Long): TransactionVersion {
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
