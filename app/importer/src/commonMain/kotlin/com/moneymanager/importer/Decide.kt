package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.preserveTransactionVersion
import com.moneymanager.database.purchaseOf
import com.moneymanager.database.refundsOf
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.observationmatcher.ChosenFact
import com.moneymanager.observationmatcher.timestampOf
import com.moneymanager.observationmatcher.toLedgerUnits

/**
 * Corrects the amounts of lines, one decision for each, in one change. Both sides of a payment are one edit, so the
 * transaction must still add up: if it doesn't, nothing is saved.
 */
suspend fun LedgerDatabase.correctAmounts(
    amounts: Map<Long, BigDecimal>,
    at: ChangeStamp,
): List<Long> {
    require(amounts.isNotEmpty()) { "A correction needs a line" }
    return decide(at, amounts.keys.map { lineRecord(it) }) { change ->
        amounts.map { [line, amount] ->
            newDecision(change, lineRecord(line)).also { write.decisionsQueries.correctAmount(it, line, amount.toLedgerUnits()) }
        }
    }
}

/** Corrects the date, and perhaps the time, of a record's event. It dates the amounts that this record knows about. */
suspend fun LedgerDatabase.correctDate(
    record: Long,
    time: EventTime,
    at: ChangeStamp,
): Long =
    decide(at, listOf(record)) { change ->
        val [timestamp, dateOnly] =
            when (time) {
                is EventTime.DateOnly -> timestampOf(time.date) to 1L
                is EventTime.Exact -> time.instant.toEpochMilliseconds() to 0L
            }
        newDecision(change, record).also { write.decisionsQueries.correctTimestamp(it, timestamp, dateOnly) }
    }

/** Corrects the description of a record's event. */
suspend fun LedgerDatabase.correctDescription(
    record: Long,
    description: String,
    at: ChangeStamp,
): Long {
    require(description.isNotBlank()) { "A description can't be blank" }
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { write.decisionsQueries.correctDescription(it, description) }
    }
}

/**
 * Says which account a line is really about. An account that isn't there yet is named, and made with the same save. Nobody
 * can be said to have had it: that is what a source leaves open.
 */
suspend fun LedgerDatabase.correctAccount(
    line: Long,
    account: AnswerAccount,
    at: ChangeStamp,
): Long {
    require(account != AnswerAccount.Unknown) { "Choose the account that the amount is about" }
    val record = lineRecord(line)
    return decide(at, listOf(record)) { change ->
        val chosen = accountOfAnswer(account, change, at)
        newDecision(change, record).also { write.reconciliationQueries.chooseLineAccount(it, line, chosen) }
    }
}

/** Says which asset a line is really in. */
suspend fun LedgerDatabase.correctAsset(
    line: Long,
    asset: Long,
    at: ChangeStamp,
): Long {
    val record = lineRecord(line)
    requireKind(asset, EntityKind.ASSET)
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { write.decisionsQueries.correctAsset(it, line, asset) }
    }
}

/** Says that a record's event did happen, though its source says otherwise, as of a declined card payment. */
suspend fun LedgerDatabase.happened(
    record: Long,
    at: ChangeStamp,
): Long =
    decide(at, listOf(record)) { change ->
        newDecision(change, record).also { write.decisionsQueries.insertHappenedDecision(it) }
    }

/**
 * Believes this record for one fact, even if a newer record says otherwise. Nothing is copied: the decision points at the
 * record's first line, and holds for every leg the record supports.
 */
suspend fun LedgerDatabase.believe(
    record: Long,
    fact: ChosenFact,
    at: ChangeStamp,
): Long {
    val line =
        read.ledgerQueries
            .recordLines(record)
            .awaitAsList()
            .first()
            .id
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { write.decisionsQueries.useLine(it, line, fact.name) }
    }
}

/** Says that two records are the same event (joining them), or are not (taking them apart). */
suspend fun LedgerDatabase.decideSameEvent(
    record: Long,
    other: Long,
    same: Boolean,
    at: ChangeStamp,
): Long {
    require(record != other) { "A record is always the same event as itself" }
    val write: suspend (Long) -> Long = { change ->
        newDecision(change, record).also { write.decisionsQueries.decideSameEvent(it, other, if (same) 1L else 0L) }
    }
    val about = listOf(record, other)
    return if (sameEventOnlyCompares(record, other)) decideShown(at, about, write) else decide(at, about, write)
}

/**
 * Says that nobody knows what the difference between the amounts of a record's event was, so the rest goes to Unidentified.
 * Records that name each other and differ can then be one event.
 */
suspend fun LedgerDatabase.decideDifferenceUnknown(
    record: Long,
    at: ChangeStamp,
): Long =
    decide(at, listOf(record)) { change ->
        newDecision(change, record).also { write.decisionsQueries.differenceUnknown(it) }
    }

/** Says that a record's event did not happen, or should not count. Its transaction is shown and never counted. */
suspend fun LedgerDatabase.voidRecord(
    record: Long,
    reason: String,
    at: ChangeStamp,
): Long {
    require(reason.isNotBlank()) { "A void decision needs a reason" }
    val write: suspend (Long) -> Long = { change ->
        newDecision(change, record).also { write.decisionsQueries.insertVoidDecision(it, reason) }
    }
    return if (voidOnlyCompares(record)) decideShown(at, listOf(record), write) else decide(at, listOf(record), write)
}

/** Undoes a decision. The sources are believed again. One that lost its target is forgotten. */
suspend fun LedgerDatabase.withdrawDecision(
    decision: Long,
    at: ChangeStamp,
) {
    this.transaction {
        require(
            read.decisionsQueries.decisionInForce(decision).awaitAsOne() || read.decisionsQueries.isUnpaired(decision).awaitAsOne(),
        ) { "Decision $decision is not in force" }
        val change = newChange(at)
        val records = read.decisionsQueries.decisionRecords(decision).awaitAsList()
        preserveShown(records, change)
        // Asked before it goes, as what it is about says whether anything can change by it.
        val quiet = decisionOnlyShows(decision) || decisionOnlyCompares(decision)
        write.decisionsQueries.withdrawDecision(decision, change)
        if (quiet) {
            shown(change)
            return@transaction
        }
        entityDecisionHistory(decision, change, "REMOVED")
        // Only what a person decided about accounts, people and assets can change who is who.
        if (records.isEmpty()) {
            refreshAccountRecognition(change)
            refreshAssetRecognition(change)
        }
        settle(change)
    }
}

internal suspend fun LedgerDatabase.decisionOnlyShows(decision: Long): Boolean =
    read.decisionsQueries.decisionOnlyShows(decision).awaitAsOne()

private suspend fun LedgerDatabase.lineRecord(line: Long): Long =
    requireNotNull(read.decisionsQueries.lineRecord(line).awaitAsOneOrNull()) { "There is no line $line" }

internal suspend fun LedgerDatabase.requireKind(
    entity: Long,
    kind: EntityKind,
) = require(kindOf(entity) == kind) { "Not an ${kind.name.lowercase()}: $entity" }

/** The account that an answer names, made if it is new. Nobody is no account, which callers refuse. */
internal suspend fun LedgerDatabase.accountOfAnswer(
    account: AnswerAccount,
    change: Long,
    at: ChangeStamp,
): Long =
    when (account) {
        is AnswerAccount.Known -> account.account.also { requireKind(it, EntityKind.ACCOUNT) }
        is AnswerAccount.Fees -> feeAccountOf(account.account, change)
        is AnswerAccount.New -> namedAccount(account.name, change, at)
        is AnswerAccount.NewFees -> feeAccountOf(namedAccount(account.name, change, at), change)
        AnswerAccount.Unknown -> error("Callers refuse it")
    }

/** An account that a person names, as what a person types: it goes again if that is undone. A name that is there is that one. */
internal suspend fun LedgerDatabase.namedAccount(
    name: String,
    change: Long,
    at: ChangeStamp,
): Long {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "A new account needs a name" }
    val writer = ReportedEntityWriter(this, newTypedSource(change, at))
    val record = checkNotNull(writer.storeAccount(AccountRecord(listOf(Fact(trimmed)), emptyList())))
    refreshAccountRecognition(change)
    return read.entitiesQueries.recordEntity(record).awaitAsOne()
}

/**
 * Saves what only shows differently, such as a category: nothing is matched again. The earlier versions that were kept
 * of transactions which come out the same are dropped, and the database's mark is renewed.
 */
internal suspend fun LedgerDatabase.shown(change: Long) {
    keepOnlyDifferences(change)
    write.ledgerQueries.renewMark()
}

internal suspend fun LedgerDatabase.newDecision(
    change: Long,
    record: Long,
): Long {
    this.write.decisionsQueries.insertDecision(change)
    val decision =
        this.read.ledgerQueries
            .lastId()
            .awaitAsOne()
    this.write.decisionsQueries.insertRecordTarget(decision, record)
    return decision
}

/**
 * Records a person's decisions as one change and works everything out again. The records it is about must still be
 * counted afterwards, and not set aside because their sides no longer agree: otherwise nothing is saved.
 */
internal suspend fun <T> LedgerDatabase.decide(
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
internal suspend fun LedgerDatabase.preserveShown(
    records: List<Long>,
    change: Long,
) {
    for (transaction in records
        .mapNotNull {
            this.read.ledgerQueries
                .recordTransaction(it)
                .awaitAsOneOrNull()
        }.distinct()) {
        for (shown in listOfNotNull(transaction, purchaseOf(transaction)) + refundsOf(transaction)) {
            this
                .preserveTransactionVersion(shown, change)
        }
    }
}

/** Says that a line is one side of an exchange. It is said of each side, and is saved only once both balance. */
suspend fun LedgerDatabase.markExchanged(
    line: Long,
    at: ChangeStamp,
): Long {
    val record = lineRecord(line)
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { write.decisionsQueries.markExchanged(it, line) }
    }
}
