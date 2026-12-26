package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.GapKind
import kotlin.time.Instant

/** Something a record's source left out, which nobody has answered and nothing has worked out yet. */
data class OpenGap(
    val record: Long,
    val name: String,
    val kind: GapKind,
)

/** The account of a line a person types. */
sealed interface AnswerAccount {
    /** An account the database has. */
    data class Known(
        val account: Long,
    ) : AnswerAccount

    /** An account the answer names for the first time. */
    data class New(
        val name: String,
    ) : AnswerAccount

    /** Where the fees of this account go. If it has no fee account yet, the answer opens it. */
    data class Fees(
        val account: Long,
    ) : AnswerAccount

    /** Nobody knows where it went. It stays on Unidentified. */
    data object Unknown : AnswerAccount
}

/** One amount of an answer. Every line of an answer is a claim, as a person is not the account's statement. */
data class AnswerLine(
    val account: AnswerAccount,
    val asset: Long,
    val amount: BigDecimal,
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
suspend fun MoneyManagerDatabase.openGaps(): List<OpenGap> {
    val unanswered =
        this.reconciliationQueries
            .openGaps()
            .awaitAsList()
            .map { OpenGap(it.record_id, it.name, GapKind.valueOf(it.kind)) }
    if (unanswered.isEmpty()) return emptyList()
    val records = this.recordsForMatching().associateBy { it.id }
    val gapNames =
        this.reconciliationQueries
            .allGaps()
            .awaitAsList()
            .groupBy({ it.record_id }, { it.name })
    return unanswered.filterNot { gap ->
        when (gap.kind) {
            GapKind.PART -> this.addsUpWithoutUnidentified(gap.record)
            GapKind.EVENT -> records[gap.record]?.let { listedWithoutGap(it, gap.name, records.values, gapNames) } == true
        }
    }
}

private suspend fun MoneyManagerDatabase.addsUpWithoutUnidentified(record: Long): Boolean {
    val transaction = this.ledgerQueries.recordTransaction(record).awaitAsOneOrNull() ?: return false
    return this.ledgerQueries
        .transactionLegsWithAccounts(transaction)
        .awaitAsList()
        .none { it.account_id == null && it.account == UNIDENTIFIED }
}

/** Another source speaks for the record's account before and after that day, and none of its records has that gap. */
private fun listedWithoutGap(
    record: Record,
    gap: String,
    records: Collection<Record>,
    gapNames: Map<Long, List<String>>,
): Boolean {
    if (!record.speaks) return false
    val account = record.own.movement
    return records
        .filter { it.speaks && it.source != record.source && it.own.movement.sameAccountAs(account) }
        .groupBy { it.source }
        .values
        .any { listed ->
            listed.minOf { it.date } <= record.date && record.date <= listed.maxOf { it.date } &&
                listed.none { gap in gapNames[it.id].orEmpty() }
        }
}

internal fun Movement.sameAccountAs(other: Movement): Boolean =
    if (accountId != null && other.accountId != null) accountId == other.accountId else account == other.account

/**
 * Answers a gap with lines a person typed. The answer is a record of its own, from a source of kind PERSON, so nothing that
 * reads transactions has to know that a gap was there. A part of an event is said to be the same event as the record.
 */
suspend fun MoneyManagerDatabase.answerGap(
    record: Long,
    gap: String,
    lines: List<AnswerLine>,
    at: Instant,
): Long {
    require(lines.isNotEmpty()) { "An answer needs a line" }
    require(lines.none { it.amount.compareTo(BigDecimal.ZERO) == 0 }) { "An answer's line moves something" }
    lines.forEach { requireFitsLedger(it.amount) }
    val kind = this.openGapKind(record, gap)
    return decide(at, listOf(record)) { change ->
        val answer = this.typedAnswer(record, gap, lines, at, change)
        this.refreshAccountRecognition(change)
        this.refreshAssetRecognition(change)
        if (kind == GapKind.PART) {
            newDecision(change, record).also { this.decisionsQueries.decideSameEvent(it, answer, 1L) }
        }
        newDecision(change, record).also { this.reconciliationQueries.answerGap(it, gap, answer) }
    }
}

/** Says that nothing is missing after all. */
suspend fun MoneyManagerDatabase.nothingMissing(
    record: Long,
    gap: String,
    at: Instant,
): Long {
    this.openGapKind(record, gap)
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { this.reconciliationQueries.dismissGap(it, gap) }
    }
}

private suspend fun MoneyManagerDatabase.openGapKind(
    record: Long,
    gap: String,
): GapKind {
    val named =
        this.reconciliationQueries
            .gapsForRecord(record)
            .awaitAsList()
            .singleOrNull { it.name == gap }
    requireNotNull(named) { "The record has no such gap" }
    require(
        this.reconciliationQueries
            .openGaps()
            .awaitAsList()
            .any { it.record_id == record && it.name == gap },
    ) {
        "The gap is answered already"
    }
    return GapKind.valueOf(named.kind)
}

private suspend fun MoneyManagerDatabase.typedAnswer(
    record: Long,
    gap: String,
    lines: List<AnswerLine>,
    at: Instant,
    change: Long,
): Long {
    val ledger = this.ledgerQueries
    val entities = this.entitiesQueries
    val date = ledger.recordById(record).awaitAsOne().event_date
    ledger.insertSource(at.toString())
    val source = ledger.lastId().awaitAsOne()
    ledger.insertRecord(source, date, gap)
    val answer = ledger.lastId().awaitAsOne()
    // The answer for half of an exchange is its other half.
    val exchanged = ledger.exchangedLines().awaitAsList().toSet()
    val half = ledger.recordLines(record).awaitAsList().any { it.id in exchanged }
    val writer = ReportedEntityWriter(this, source)
    lines.forEachIndexed { position, line ->
        val symbol = this.assetsQueries.assetSymbol(line.asset).awaitAsOne()
        val chosen =
            when (val given = line.account) {
                is AnswerAccount.Fees -> AnswerAccount.Known(this.feeAccountOf(given.account, change))
                else -> given
            }
        val account =
            when (chosen) {
                is AnswerAccount.Known -> entities.entityName(chosen.account).awaitAsOne()
                is AnswerAccount.New -> chosen.name.trim().also { require(it.isNotEmpty()) { "A new account needs a name" } }
                else -> UNIDENTIFIED
            }
        ledger.insertLine(answer, source, position.toLong(), "CLAIMED", account, symbol, line.amount.toString())
        val lineId = ledger.lastId().awaitAsOne()
        if (half) ledger.markLineExchanged(lineId)
        this.assetsQueries.saveLineAssetRecord(lineId, this.typedRecord(source, line.asset, EntityKind.ASSET))
        when (chosen) {
            is AnswerAccount.Known -> {
                entities.saveLineAccountRecord(lineId, this.typedRecord(source, chosen.account, EntityKind.ACCOUNT))
            }

            is AnswerAccount.New -> {
                writer.storeAccount(AccountRecord(listOf(Fact(account)), emptyList()))?.let { entities.saveLineAccountRecord(lineId, it) }
            }

            else -> {}
        }
    }
    return answer
}

/**
 * For each part of an event still missing, a record of another source left on its own that would explain it: what it says
 * arrived, in the same asset, at about the same time, with the rest as a fee. Taking one is answering with its lines.
 */
suspend fun MoneyManagerDatabase.suggestedAnswers(): List<GapSuggestion> {
    val open = this.openGaps().filter { it.kind == GapKind.PART }
    if (open.isEmpty()) return emptyList()
    val groups = match(this.recordsForMatching())
    val records = groups.flatten().associateBy { it.id }
    val alone = groups.filter { it.size == 1 }.map { it.single() }.filter { it.speaks && !it.trade }
    return open.flatMap { gap ->
        val record = records[gap.record]?.takeIf { it.speaks } ?: return@flatMap emptyList()
        val sent = record.own.movement
        val asset = sent.assetId ?: return@flatMap emptyList()
        alone
            .filter { candidate ->
                val arrived = candidate.own.movement
                candidate.source != record.source && arrived.accountId != null && !arrived.sameAccountAs(sent) &&
                    (if (arrived.assetId != null) arrived.assetId == asset else arrived.asset == sent.asset) &&
                    (arrived.amount > BigDecimal.ZERO) != (sent.amount > BigDecimal.ZERO) && arrived.amount.abs() < sent.amount.abs() &&
                    recordsFitWindow(record, candidate)
            }.sortedBy { timeDistance(record, it) }
            .map { candidate ->
                val arrived = candidate.own.movement
                GapSuggestion(
                    gap,
                    listOf(
                        AnswerLine(AnswerAccount.Known(checkNotNull(arrived.accountId)), asset, arrived.amount),
                        AnswerLine(
                            sent.accountId?.let { AnswerAccount.Fees(it) } ?: AnswerAccount.New(feeAccountName(sent.account)),
                            asset,
                            -(sent.amount + arrived.amount),
                        ),
                    ),
                    candidate.id,
                )
            }
    }
}
