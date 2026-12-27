package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.GapKind
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.observationmatcher.DEFAULT_WINDOW
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.businessDaysApart
import com.moneymanager.observationmatcher.feeAccountName
import com.moneymanager.observationmatcher.recordsFitWindow
import com.moneymanager.observationmatcher.timeDistance
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** An amount another source has, that could be what a record with a gap lacks. */
private class Offered(
    val record: Long,
    /** Our account that it is about, or none if nobody knows. */
    val account: Long?,
    val asset: Long,
    val amount: BigDecimal,
    /** How far in time it is from the record with the gap. */
    val distance: Long,
)

/**
 * For each part of an event still missing, what another source has that would explain it: what a record of our own left
 * on its own says, or what a comparison lists. Of a payment, that is what arrived, in the same asset, with the rest as a fee.
 * Of half of an exchange, it is the other half. Taking one is answering with its lines. It reads which records make which
 * transaction as they are stored, and matches nothing again.
 */
suspend fun LedgerDatabase.suggestedAnswers(): List<GapSuggestion> {
    val open = this.openGaps().filter { it.kind == GapKind.PART }
    if (open.isEmpty()) return emptyList()
    val records = this.recordsForMatching().associateBy { it.id }
    val alone =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .groupBy { it.transaction_id }
            .values
            .mapNotNull { it.singleOrNull()?.record_id }
            .mapNotNull(records::get)
            .filter { it.speaks && !it.trade }
    val comparisons =
        read.reconciliationQueries
            .allComparisons()
            .awaitAsList()
            .map { comparisonState(it.id) }
    return open.flatMap { gap ->
        val record = records[gap.record]?.takeIf { it.speaks } ?: return@flatMap emptyList()
        val sent = record.own.movement
        val asset = sent.assetId ?: return@flatMap emptyList()
        val exchange = record.own.exchanged
        val own = alone.filter { it.source != record.source && recordsFitWindow(record, it) }.mapNotNull { offered(record, it) }
        val compared = comparisons.flatMap { offeredBy(record, it) }
        (own.sortedBy { it.distance } + compared.sortedWith(compareByDescending<Offered> { it.amount.abs() }.thenBy { it.distance }))
            .filter { offered ->
                val opposite = (offered.amount > BigDecimal.ZERO) != (sent.amount > BigDecimal.ZERO)
                if (exchange) {
                    opposite && offered.asset != asset && offered.account == sent.accountId
                } else {
                    opposite && offered.asset == asset && offered.account != sent.accountId &&
                        offered.amount.abs() < sent.amount.abs()
                }
            }.map { offered -> suggestion(gap, record, offered, asset) }
            .distinctBy { it.lines }
    }
}

private fun suggestion(
    gap: OpenGap,
    record: Record,
    offered: Offered,
    asset: Long,
): GapSuggestion {
    val sent = record.own.movement
    val account = offered.account?.let { AnswerAccount.Known(it) } ?: AnswerAccount.Unknown
    val lines = mutableListOf(AnswerLine(account, offered.asset, offered.amount))
    if (!record.own.exchanged) {
        val payer = sent.accountId?.let { AnswerAccount.Fees(it) } ?: AnswerAccount.New(feeAccountName(sent.account))
        lines += AnswerLine(payer, asset, -(sent.amount + offered.amount))
    }
    return GapSuggestion(gap, lines, offered.record)
}

/** What a record of our own says of itself. One that only says where money arrived names the account. */
private fun offered(
    record: Record,
    candidate: Record,
): Offered? {
    val movement = candidate.own.movement
    val account = movement.accountId ?: return null
    val asset = movement.assetId ?: return null
    return Offered(candidate.id, account, asset, movement.amount, timeDistance(record, candidate))
}

/**
 * The amounts a comparison lists beside what the record says was sent: of the other side of a payment, or of the other half
 * of an exchange. Only of an event that lists the sending account at about that time.
 */
private fun offeredBy(
    record: Record,
    comparison: ComparisonState,
): List<Offered> {
    val sent = record.own.movement
    val account = sent.accountId ?: return emptyList()
    return comparison.visible.flatMap { event ->
        val date = event.time.toLocalDateTime(TimeZone.UTC).date
        val fits = record.days.any { businessDaysApart(it, date, DEFAULT_WINDOW, record.holidays, record.weekend) <= DEFAULT_WINDOW }
        val linked = { line: ComparisonLine -> line.comparisonAccount?.let { comparison.links[it] }.orEmpty() }
        val gives =
            event.lines.any {
                account in linked(it) && it.asset == sent.assetId && (it.amount > BigDecimal.ZERO) == (sent.amount > BigDecimal.ZERO)
            }
        if (!fits || !gives) return@flatMap emptyList()
        val distance = record.instant?.let { (it - event.time).absoluteValue.inWholeMilliseconds } ?: 0L
        event.lines.mapNotNull { line ->
            line.asset?.let { Offered(event.id, linked(line).singleOrNull(), it, line.amount, distance) }
        }
    }
}
