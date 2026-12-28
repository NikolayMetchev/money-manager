package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.observationmatcher.ChosenFact
import com.moneymanager.observationmatcher.Coverage
import com.moneymanager.observationmatcher.CoverageKey
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.RecordDecisions
import com.moneymanager.observationmatcher.SATURDAY_SUNDAY
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.Word
import com.moneymanager.observationmatcher.businessDaysApart
import com.moneymanager.observationmatcher.coverageKey
import com.moneymanager.observationmatcher.matchStep
import com.moneymanager.observationmatcher.plain
import com.moneymanager.observationmatcher.rests
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** What a fact of a transaction rests on (ui/evidence.md, "Every fact says what it rests on"). */
enum class Rests {
    /** The one source that says it, or all that do say the same. */
    AGREED,

    /** The sources differ, and the newest was taken. */
    NEWEST,

    /** The dates differ, and the earliest was taken. */
    EARLIEST,

    /** A person chose a record. */
    CHOSEN,

    /** A person typed it. */
    TYPED,

    /** No record states it. */
    WORKED_OUT,

    /** Nobody says where this went. */
    NOBODY,
}

data class FactReason(
    val rests: Rests,
    /** The record that was used, if a record was. */
    val used: Long?,
    /** The decision in force that settled it, which `Withdraw` takes back. */
    val decision: Long?,
    /** What each record says, by record. A record that says nothing of it isn't here. */
    val said: Map<Long, String>,
)

/** Why two records of a transaction are one event. */
enum class JoinedBy {
    PERSON,
    IDENTIFIER,
    ANSWER,
    SAME_LINE,
    EACH_NAMES_THE_OTHER,
    ONE_NAMES_THE_OTHER,
    EXCHANGE,
    AMOUNT_AND_TIME,

    /** Nothing explains it, as after the rules changed, or it rests on records that add up. */
    UNKNOWN,
}

data class Join(
    val record: Long,
    val other: Long,
    val by: JoinedBy,
    /** The shared identifier, or the days between the two. */
    val detail: String = "",
    /** For amount and time alone: how many days apart the two are as matching counts them. */
    val workingDays: Int = 0,
    /** The holidays between the two, which weren't counted. */
    val holidays: List<LocalDate> = emptyList(),
    /** The decision, where a person joined them. */
    val decision: Long? = null,
)

data class Explanation(
    val date: FactReason,
    val description: FactReason,
    /** Whether it happened, when anything says that it did not or a person decided. */
    val happened: FactReason,
    /** By leg. */
    val amounts: Map<Long, FactReason>,
    /** One for each record after the first: how it joined those before it. */
    val joins: List<Join>,
    val newer: List<NewerEvidence>,
)

private class Explained(
    val record: Record,
    val legs: Map<Long, List<Line>>,
    val source: Long,
)

/** Why a transaction is as it is, with the rules that work transactions out. Null if there is no such transaction. */
suspend fun LedgerDatabase.explainTransaction(transaction: Long): Explanation? =
    this.transactionWithResult {
        val stored = read.ledgerQueries.transaction(transaction).awaitAsOneOrNull() ?: return@transactionWithResult null
        val explained = explainedRecords(transaction)
        val records = explained.map { it.record }
        val concluded = Conclusion(records, emptyList())
        val decisions = decisionsInForce()
        Explanation(
            date = dateReason(records, concluded.date),
            description = descriptionReason(records, stored.description),
            happened = voidReason(records, stored.void_reason),
            amounts = amountReasons(transaction, explained, decisions),
            joins = joins(explained),
            newer = newerEvidence(transaction),
        )
    }

private suspend fun LedgerDatabase.explainedRecords(transaction: Long): List<Explained> {
    val queries = read.queriesQueries
    val decisions = decisionsInForce()
    val lines = queries.explainLines(transaction).awaitAsList().groupBy { it.record_id }
    val identifiers = queries.explainIdentifiers(transaction).awaitAsList().groupBy { it.record_id }
    val calendars = matchingCalendars()
    return queries.explainRecords(transaction).awaitAsList().map { row ->
        val recordLines = lines[row.id].orEmpty()
        val chosen =
            recordLines
                .flatMap { decisions.chosen[it.id].orEmpty().entries }
                .groupBy({ it.key }, { it.value })
                .mapValues { [_, ids] -> ids.max() }
        val built =
            recordLines.map { line ->
                line.leg_id to
                    Line(
                        if (line.standing == "OWN") Standing.Own else Standing.Claimed,
                        Movement(line.account, line.asset, BigDecimal(line.amount), line.account_id, line.asset_id),
                        id = line.id,
                        correction = decisions.amounts[line.id],
                        chosen = chosen,
                    )
            }
        val own = recordLines.firstOrNull { it.standing == "OWN" }
        val calendar = calendars.of(own?.let { decisions.accounts[it.id]?.value ?: it.account_id })
        val instant = row.instant.ifEmpty { null }?.let(Instant::parse)
        Explained(
            Record(
                SourceKey(row.checksum),
                if (instant != null && calendar != null) instant.toLocalDateTime(calendar.zone).date.toString() else row.event_date,
                row.description,
                built.map { it.second },
                id = row.id,
                // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
                identifiers =
                    identifiers[row.id].orEmpty().map { TransactionIdentifier(it.name, it.identifier_value) }.toSet(),
                window = row.business_days.takeIf { it >= 0 }?.toInt(),
                instant = instant,
                holidays = calendar?.holidays.orEmpty(),
                weekend = calendar?.weekend ?: SATURDAY_SUNDAY,
                producedAt = Instant.parse(row.produced_at),
                strategy = row.strategy.ifEmpty { null },
                decided = decisions.records[row.id] ?: RecordDecisions(),
                voidReason = row.void_reason.ifEmpty { null },
            ),
            built.filter { it.first != 0L }.groupBy({ it.first }, { it.second }),
            row.source_id,
        )
    }
}

private val byAge = compareBy<Record> { it.producedAt }.thenBy { it.id }

private fun chosenBy(
    records: List<Record>,
    fact: ChosenFact,
): Pair<Record, Word>? =
    records
        .flatMap { record -> record.lines.mapNotNull { line -> line.chosen[fact]?.let { record to it } } }
        .maxByOrNull { it.second }

private fun dateReason(
    records: List<Record>,
    date: String,
): FactReason {
    val said = records.associate { it.id to it.date }
    val typed = records.mapNotNull { it.decided.time }.maxByOrNull { it.word }
    val chosen = chosenBy(records, ChosenFact.DATE)
    val used = records.sortedWith(byAge).lastOrNull { it.date == date }?.id
    return when {
        typed != null && (chosen == null || typed.word > chosen.second) -> FactReason(Rests.TYPED, null, typed.word.decision, said)
        chosen != null -> FactReason(Rests.CHOSEN, chosen.first.id, chosen.second.decision, said)
        said.values.distinct().size > 1 -> FactReason(Rests.EARLIEST, used, null, said)
        else -> FactReason(Rests.AGREED, used, null, said)
    }
}

private fun descriptionReason(
    records: List<Record>,
    description: String,
): FactReason {
    val said = records.filter { it.description.isNotBlank() }.associate { it.id to it.description }
    val typed = records.mapNotNull { it.decided.description }.maxByOrNull { it.word }
    val chosen = chosenBy(records, ChosenFact.DESCRIPTION)
    val used = records.sortedWith(byAge).lastOrNull { it.description == description }?.id
    return when {
        typed != null && (chosen == null || typed.word > chosen.second) -> FactReason(Rests.TYPED, null, typed.word.decision, said)
        chosen != null -> FactReason(Rests.CHOSEN, chosen.first.id, chosen.second.decision, said)
        said.values.distinct().size > 1 -> FactReason(Rests.NEWEST, used, null, said)
        else -> FactReason(Rests.AGREED, used, null, said)
    }
}

private fun voidReason(
    records: List<Record>,
    reason: String?,
): FactReason {
    val said = records.mapNotNull { record -> record.voidReason?.let { record.id to it } }.toMap()
    val typed =
        (
            records.mapNotNull { it.decided.void?.word } + records.mapNotNull { it.decided.happened }
        ).maxOrNull()
    val chosen = chosenBy(records, ChosenFact.VOID)
    return when {
        typed != null && (chosen == null || typed > chosen.second) -> {
            FactReason(Rests.TYPED, null, typed.decision, said)
        }

        chosen != null -> {
            FactReason(Rests.CHOSEN, chosen.first.id, chosen.second.decision, said)
        }

        else -> {
            FactReason(
                if (reason != null && said.size < records.size) Rests.NEWEST else Rests.AGREED,
                records.sortedWith(byAge).lastOrNull { it.voidReason == reason }?.id,
                null,
                said,
            )
        }
    }
}

private suspend fun LedgerDatabase.amountReasons(
    transaction: Long,
    explained: List<Explained>,
    decisions: DecisionsInForce,
): Map<Long, FactReason> {
    val workedOut =
        read.queriesQueries
            .legDetails(transaction)
            .awaitAsList()
            .associate { it.id to it.worked_out }
    return read.ledgerQueries.transactionLegsWithAccounts(transaction).awaitAsList().associate { leg ->
        val supporting = explained.flatMap { one -> one.legs[leg.id].orEmpty().map { one.record to it } }
        val said = supporting.associate { [record, line] -> record.id to line.movement.amount.plain() }
        val amount = BigDecimal(leg.amount)
        val typed = supporting.mapNotNull { decisions.amounts[it.second.id]?.word }.maxOrNull()
        val chosen =
            supporting.mapNotNull { [record, line] -> line.chosen[ChosenFact.AMOUNT]?.let { record to it } }.maxByOrNull { it.second }
        val used =
            supporting
                .filter {
                    it.second.movement.amount
                        .compareTo(amount) == 0
                }.map { it.first }
                .maxWithOrNull(byAge)
                ?.id
        val differs = supporting.map { it.second.movement.amount }.any { it.compareTo(amount) != 0 }
        leg.id to
            when {
                typed != null && (chosen == null || typed > chosen.second) -> {
                    FactReason(Rests.TYPED, null, typed.decision, said)
                }

                chosen != null -> {
                    FactReason(Rests.CHOSEN, chosen.first.id, chosen.second.decision, said)
                }

                !workedOut[leg.id].isNullOrEmpty() -> {
                    FactReason(Rests.WORKED_OUT, null, null, said)
                }

                supporting.isEmpty() || (supporting.none { it.second.standing == Standing.Own } && leg.account == UNIDENTIFIED) -> {
                    FactReason(Rests.NOBODY, null, null, said)
                }

                differs -> {
                    FactReason(Rests.NEWEST, used, null, said)
                }

                else -> {
                    FactReason(Rests.AGREED, used, null, said)
                }
            }
    }
}

/** How each record after the first joined those before it, by the surest of the ways that hold. */
private suspend fun LedgerDatabase.joins(explained: List<Explained>): List<Join> {
    val coverage = mutableMapOf<CoverageKey, Coverage>()
    for (one in explained) {
        for (line in one.record.lines.filter { it.standing == Standing.Own }) {
            val account = line.movement.accountId ?: continue
            val days = read.queriesQueries.explainCoverage(account, one.source).awaitAsOne()
            if (days.first_date.isNotEmpty()) {
                coverage[coverageKey(one.record, line.movement)] = Coverage(days.first_date, days.last_date)
            }
        }
    }
    val records = explained.map { it.record }
    return records.indices.drop(1).map { index ->
        records.take(index).map { earlier -> join(earlier, records[index], coverage) }.minBy { it.by.ordinal }
    }
}

private fun join(
    first: Record,
    second: Record,
    coverage: Map<CoverageKey, Coverage>,
): Join {
    fun joined(
        by: JoinedBy,
        detail: String = "",
        decision: Long? = null,
    ) = Join(second.id, first.id, by, detail, decision = decision)
    val decided =
        listOfNotNull(first.decided.sameEvent[second.id], second.decided.sameEvent[first.id]).maxByOrNull { it.word }
    if (decided?.value == true) return joined(JoinedBy.PERSON, decision = decided.word.decision)
    val shared = first.identifiers.intersect(second.identifiers).firstOrNull()
    if (shared != null) return joined(JoinedBy.IDENTIFIER, "${shared.type} ${shared.value}")
    if (!first.speaks || !second.speaks) return joined(JoinedBy.ANSWER)
    val from = minOf(first.days.first(), second.days.first())
    val to = maxOf(first.days.first(), second.days.first())
    val days = to.toEpochDays() - from.toEpochDays()
    // A day is open only if it is at both places, as matching counts it.
    val closed = first.holidays + second.holidays
    val weekend = first.weekend or second.weekend
    val working = businessDaysApart(from, to, Int.MAX_VALUE, closed, weekend)
    val holidays =
        (from.toEpochDays() + 1..to.toEpochDays())
            .filter { !rests(it, weekend) }
            .map { LocalDate.fromEpochDays(it) }
            .filter { it in closed }
    return when (matchStep(first, second, coverage)) {
        SAME_LINE_STEP -> {
            joined(JoinedBy.SAME_LINE)
        }

        EACH_STEP -> {
            joined(JoinedBy.EACH_NAMES_THE_OTHER)
        }

        ONE_STEP -> {
            joined(JoinedBy.ONE_NAMES_THE_OTHER)
        }

        else -> {
            val mine = first.lines.filter { it.standing == Standing.Own }.map { it.movement }
            val theirs = second.lines.filter { it.standing == Standing.Own }.map { it.movement }
            val assetsDiffer = mine.any { a -> theirs.any { b -> a.asset != b.asset } }
            val directionsDiffer = mine.any { a -> theirs.any { b -> (a.amount > BigDecimal.ZERO) != (b.amount > BigDecimal.ZERO) } }
            val sameSize = mine.any { a -> theirs.any { b -> a.amount.abs().compareTo(b.amount.abs()) == 0 } }
            when {
                assetsDiffer && directionsDiffer -> joined(JoinedBy.EXCHANGE)
                sameSize -> joined(JoinedBy.AMOUNT_AND_TIME, days.toString()).copy(workingDays = working, holidays = holidays)
                else -> joined(JoinedBy.UNKNOWN)
            }
        }
    }
}

private const val SAME_LINE_STEP = 2
private const val EACH_STEP = 3
private const val ONE_STEP = 4
