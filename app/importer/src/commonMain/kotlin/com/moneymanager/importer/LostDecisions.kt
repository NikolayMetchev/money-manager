package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.DecidedDetail
import com.moneymanager.database.DecisionKind
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LostDecision
import com.moneymanager.database.LostLine
import com.moneymanager.database.RecordContext
import com.moneymanager.database.lostDecisionOf
import com.moneymanager.database.unpairedDecision
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.observationmatcher.plain
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.abs

// Decisions that a new reading left without a target (history.md, "When a reading loses a target").

/**
 * The records that could be what a lost decision was about, the most like it first: from the same source, with the same
 * amounts, nearest in date, and in the same words. Of a decision about two records, they are for the one that is gone.
 */
suspend fun LedgerDatabase.lostDecisionCandidates(
    decision: Long,
    limit: Int,
): List<Long> =
    this.transactionWithResult {
        val lost = unpairedDecision(decision)?.content ?: return@transactionWithResult emptyList()
        val other = lost.other
        val otherGone =
            other != null && read.ledgerQueries.recordById(lost.record.recordId).awaitAsOneOrNull() != null &&
                read.ledgerQueries.recordById(other.record.recordId).awaitAsOneOrNull() == null
        if (other != null && otherGone) {
            recordsLike(other.record, other.source, other.lines, limit)
        } else {
            recordsLike(lost.record, lost.source, lost.lines, limit)
        }
    }

private suspend fun LedgerDatabase.recordsLike(
    was: RecordContext,
    source: Long,
    lines: List<LostLine>,
    limit: Int,
): List<Long> {
    val amounts = lines.map { BigDecimal(it.originalAmount).plain() }.sorted()
    val date = LocalDate.parse(was.date)
    return read.ledgerQueries
        .sourceRecords(source)
        .awaitAsList()
        .map { record ->
            val own =
                read.ledgerQueries
                    .recordLines(record.id)
                    .awaitAsList()
                    .map { BigDecimal(it.amount).plain() }
                    .sorted()
            Likeness(record.id, own == amounts, abs(date.daysUntil(LocalDate.parse(record.event_date))), record.description)
        }.sortedWith(
            compareByDescending<Likeness> { it.sameAmounts }
                .thenBy { it.daysApart }
                .thenByDescending { it.description == was.description }
                .thenBy { it.record },
        ).take(limit)
        .map { it.record }
}

private class Likeness(
    val record: Long,
    val sameAmounts: Boolean,
    val daysApart: Int,
    val description: String,
)

/** Makes the lost decision about its new target, and withdraws the old one. */
internal suspend fun LedgerDatabase.reapplyDecision(
    reapply: RequestDecision.Reapply,
    at: ChangeStamp,
) {
    val lost =
        requireNotNull(unpairedDecision(reapply.decision)?.takeIf { read.decisionsQueries.isUnpaired(it.decision).awaitAsOne() }) {
            "Decision ${reapply.decision} is not waiting for a target"
        }
    requireRecord(reapply.record)
    reapply.other?.let { requireRecord(it) }
    decide(at, listOfNotNull(reapply.record, reapply.other)) { change ->
        for (detail in lost.content.decided) decideAgain(detail, lost.content, reapply, change)
        write.decisionsQueries.withdrawDecision(reapply.decision, change)
    }
}

private suspend fun LedgerDatabase.decideAgain(
    detail: DecidedDetail,
    lost: LostDecision,
    reapply: RequestDecision.Reapply,
    change: Long,
) {
    val record = reapply.record
    val decision = newDecision(change, record)
    val queries = write.decisionsQueries
    when (detail.kind) {
        DecisionKind.AMOUNT -> {
            queries.correctAmount(decision, targetLine(lost, reapply), detail.value)
        }

        DecisionKind.ACCOUNT -> {
            write.reconciliationQueries.chooseLineAccount(decision, targetLine(lost, reapply), detail.value.toLong())
        }

        DecisionKind.ASSET -> {
            queries.correctAsset(decision, targetLine(lost, reapply), detail.value.toLong())
        }

        DecisionKind.EXCHANGED -> {
            queries.markExchanged(decision, targetLine(lost, reapply))
        }

        DecisionKind.USE_LINE -> {
            queries.useLine(decision, targetLine(lost, reapply), detail.value)
        }

        DecisionKind.DATE -> {
            queries.correctTimestamp(decision, detail.value.toLong(), detail.name.toLong())
        }

        DecisionKind.DESCRIPTION -> {
            queries.correctDescription(decision, detail.value)
        }

        DecisionKind.VOID -> {
            queries.insertVoidDecision(decision, detail.value)
        }

        DecisionKind.HAPPENED -> {
            queries.insertHappenedDecision(decision)
        }

        DecisionKind.DIFFERENCE_UNKNOWN -> {
            queries.differenceUnknown(decision)
        }

        DecisionKind.ADOPT -> {
            requireNotNull(read.reconciliationQueries.comparisonOfRecord(record).awaitAsOneOrNull()) {
                "Only a comparison's event is adopted"
            }
            write.reconciliationQueries.adoptComparisonRecord(decision)
        }

        DecisionKind.ATTRIBUTE -> {
            write.attributesQueries.setAttributeDecision(decision, attributeName(detail.name), detail.value)
        }

        DecisionKind.ATTRIBUTE_REMOVED -> {
            write.attributesQueries.removeAttributeDecision(decision, attributeName(detail.name))
        }

        DecisionKind.CATEGORY -> {
            val category = detail.value.toLong()
            requireNotNull(read.categoriesQueries.categoryById(category).awaitAsOneOrNull()) { "The category is gone" }
            write.categoriesQueries.categoryDecision(decision, category)
        }

        DecisionKind.NO_CATEGORY -> {
            write.categoriesQueries.categoryNoneDecision(decision)
        }

        DecisionKind.NOTHING_MISSING -> {
            requireGap(record, detail.name)
            write.reconciliationQueries.dismissGap(decision, detail.name)
        }

        DecisionKind.NO_PAYSLIP -> {
            write.reconciliationQueries.sayNoPayslip(decision, detail.value, detail.name)
        }

        DecisionKind.ANSWER -> {
            requireGap(record, detail.name)
            write.reconciliationQueries.answerGap(decision, detail.name, otherRecord(lost, reapply))
        }

        DecisionKind.SAME_EVENT -> {
            val other = otherRecord(lost, reapply)
            require(other != record) { "A record is always the same event as itself" }
            queries.decideSameEvent(decision, other, detail.value.toLong())
        }

        DecisionKind.REFUND -> {
            write.categoriesQueries.saveRefundDecision(decision, otherRecord(lost, reapply), detail.value.toLong())
        }
    }
}

private suspend fun LedgerDatabase.requireRecord(record: Long) =
    requireNotNull(read.ledgerQueries.recordById(record).awaitAsOneOrNull()) { "There is no record $record" }

private suspend fun LedgerDatabase.requireGap(
    record: Long,
    gap: String,
) = require(
    read.reconciliationQueries
        .gapsForRecord(record)
        .awaitAsList()
        .any { it.name == gap },
) { "The record has no such gap" }

private suspend fun LedgerDatabase.attributeName(name: String): Long {
    write.attributesQueries.insertAttributeName(name)
    return read.attributesQueries.attributeNameId(name).awaitAsOne()
}

private suspend fun LedgerDatabase.otherRecord(
    lost: LostDecision,
    reapply: RequestDecision.Reapply,
): Long {
    val other =
        reapply.other ?: lost.other
            ?.record
            ?.recordId
            ?.takeIf { read.ledgerQueries.recordById(it).awaitAsOneOrNull() != null }
    return requireNotNull(other) { "Choose the other record of the two" }
}

/** The line a decision about a line goes to: the one named, else the only one like the line it was about. */
private suspend fun LedgerDatabase.targetLine(
    lost: LostDecision,
    reapply: RequestDecision.Reapply,
): Long {
    val lines = read.ledgerQueries.recordLines(reapply.record).awaitAsList()
    reapply.line?.let { chosen ->
        require(lines.any { it.id == chosen }) { "The line is not of that record" }
        return chosen
    }
    val old: LostLine? = lost.lines.singleOrNull { it.lineId == lost.line }
    val like = lines.filter { it.standing == old?.standing && it.asset == old.asset && it.account == old.account }
    return requireNotNull(like.singleOrNull()?.id) { "Choose the amount that the decision is about" }
}

/** Keeps again what was kept of a lost decision, for a person to answer. */
internal suspend fun LedgerDatabase.loseAgain(
    content: String,
    at: ChangeStamp,
) {
    val lost = lostDecisionOf(content)
    decideShown(at, emptyList()) { change ->
        write.decisionsQueries.insertDecision(change)
        val decision = read.ledgerQueries.lastId().awaitAsOne()
        write.decisionsQueries.saveUnpairedDecision(decision, change, content)
        for (source in lost.sources) write.decisionsQueries.linkDecisionSource(decision, source)
    }
}
