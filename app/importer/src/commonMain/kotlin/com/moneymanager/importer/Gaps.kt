package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.GapKind
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.requireFitsLedger
import com.moneymanager.observationmatcher.sameAccountAs
import kotlinx.datetime.LocalDate

/** Something a record's source left out, which nobody has answered and nothing has worked out yet. */
data class OpenGap(
    val record: Long,
    val name: String,
    val kind: GapKind,
)

/** An answer that another source's record suggests, for a person to take or leave. */
data class GapSuggestion(
    val gap: OpenGap,
    val lines: List<AnswerLine>,
    /** The record it was worked out from. */
    val from: Long,
)

/**
 * The gaps that are still open. One is closed by a person's answer, or by saying there is nothing to add. A part of an event
 * is also closed once the event adds up without Unidentified. Another event is closed once a source without that gap lists
 * the account line by line for that day.
 */
suspend fun LedgerDatabase.openGaps(): List<OpenGap> {
    val unanswered =
        this.read.reconciliationQueries
            .openGaps()
            .awaitAsList()
            .map { OpenGap(it.record_id, it.name, GapKind.valueOf(it.kind)) }
    if (unanswered.none { it.kind == GapKind.EVENT }) {
        return unanswered.filterNot { this.addsUpWithoutUnidentified(it.record) }
    }
    val records = this.recordsForMatching().filter { it.speaks }.associateBy { it.id }
    val gapNames =
        this.read.reconciliationQueries
            .allGaps()
            .awaitAsList()
            .groupBy({ it.record_id }, { it.name })
    val coverage = mutableMapOf<Pair<Long?, String>, List<GapCoverage>>()
    return unanswered.filterNot { gap ->
        when (gap.kind) {
            GapKind.PART -> {
                this.addsUpWithoutUnidentified(gap.record)
            }

            GapKind.EVENT -> {
                val record = records[gap.record] ?: return@filterNot false
                val account = record.own.movement
                val listed =
                    coverage.getOrPut(account.accountId to account.account) {
                        gapCoverage(account, records.values, gapNames)
                    }
                listed.any { it.source != record.source && record.date in it.first..it.last && gap.name !in it.gaps }
            }
        }
    }
}

private suspend fun LedgerDatabase.addsUpWithoutUnidentified(record: Long): Boolean {
    val transaction =
        this.read.ledgerQueries
            .recordTransaction(record)
            .awaitAsOneOrNull() ?: return false
    return this.read.ledgerQueries
        .transactionLegsWithAccounts(transaction)
        .awaitAsList()
        .none { it.account_id == null && it.account == UNIDENTIFIED }
}

private data class GapCoverage(
    val source: SourceKey,
    val first: String,
    val last: String,
    val gaps: Set<String>,
)

/** Each source's coverage for this account is the same for every gap we check against it. */
private fun gapCoverage(
    account: Movement,
    records: Collection<Record>,
    gapNames: Map<Long, List<String>>,
): List<GapCoverage> =
    records
        .filter { it.own.movement.sameAccountAs(account) }
        .groupBy { it.source }
        .map { [source, listed] ->
            GapCoverage(
                source,
                listed.minOf { it.date },
                listed.maxOf { it.date },
                listed.flatMapTo(mutableSetOf()) { gapNames[it.id].orEmpty() },
            )
        }

/**
 * Answers a gap with lines a person typed. The answer is a record of its own, from a source of kind PERSON, so nothing that
 * reads transactions has to know that a gap was there. A part of an event is said to be the same event as the record.
 */
suspend fun LedgerDatabase.answerGap(
    record: Long,
    gap: String,
    lines: List<AnswerLine>,
    at: ChangeStamp,
): Long {
    require(lines.isNotEmpty()) { "An answer needs a line" }
    require(lines.none { it.amount.compareTo(BigDecimal.ZERO) == 0 }) { "An answer's line moves something" }
    lines.forEach { requireFitsLedger(it.amount) }
    val kind = this.openGapKind(record, gap)
    return decide(at, listOf(record)) { change ->
        val answer = this.typedAnswer(record, gap, lines, change, at)
        this.refreshAccountRecognition(change)
        this.refreshAssetRecognition(change)
        if (kind == GapKind.PART) {
            newDecision(change, record).also { this.write.decisionsQueries.decideSameEvent(it, answer, 1L) }
        }
        newDecision(change, record).also { this.write.reconciliationQueries.answerGap(it, gap, answer) }
    }
}

/** Says that nothing is missing after all. */
suspend fun LedgerDatabase.nothingMissing(
    record: Long,
    gap: String,
    at: ChangeStamp,
): Long {
    this.openGapKind(record, gap)
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { this.write.reconciliationQueries.dismissGap(it, gap) }
    }
}

private suspend fun LedgerDatabase.openGapKind(
    record: Long,
    gap: String,
): GapKind {
    val named =
        this.read.reconciliationQueries
            .gapsForRecord(record)
            .awaitAsList()
            .singleOrNull { it.name == gap }
    requireNotNull(named) { "The record has no such gap" }
    require(
        this.read.reconciliationQueries
            .openGaps()
            .awaitAsList()
            .any { it.record_id == record && it.name == gap },
    ) {
        "The gap is answered already"
    }
    return GapKind.valueOf(named.kind)
}

private suspend fun LedgerDatabase.typedAnswer(
    record: Long,
    gap: String,
    lines: List<AnswerLine>,
    change: Long,
    at: ChangeStamp,
): Long {
    val ledger = read.ledgerQueries
    val date = LocalDate.parse(ledger.recordById(record).awaitAsOne().event_date)
    // The answer for half of an exchange is its other half.
    val exchanged = ledger.exchangedLines().awaitAsList().toSet()
    val half = ledger.recordLines(record).awaitAsList().any { it.id in exchanged }
    val typed = lines.map { TypedLine(it.account, it.asset, it.amount, exchanged = half) }
    return insertTypedRecord(newTypedSource(change, at), TypedRecord(EventTime.DateOnly(date), gap, typed), change, at)
}
