package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.reconciliation.Compared
import com.moneymanager.reconciliation.ComparedLeg
import com.moneymanager.reconciliation.pairComparison
import kotlin.time.Instant

/** What a comparison and our accounts say, paired: see [pairComparison]. Records and decisions are named by their ids. */
data class ComparisonReport(
    val compared: Compared,
    /** Their accounts nobody linked or refused, with no account of ours by that name: for a person to link. */
    val unlinked: List<String>,
    val links: List<ComparisonLink>,
    val noneOfOurs: List<NoneOfOurs>,
    /** Events of theirs that a person said are not one of our transactions. */
    val notTheSame: List<NotTheSame>,
    /** Their events that a person, or the source, said to ignore. */
    val ignored: List<IgnoredEvent>,
    /** Their events that a person said to count. */
    val adopted: List<AdoptedEvent>,
    val notCompared: List<NotCompared>,
    /** From the first to the last of their events that count. Ours outside it aren't missing there. */
    val covered: ClosedRange<Instant>?,
    /** The files and downloads of the comparison, the newest first. */
    val sources: List<Long>,
)

/** Their account is this one of ours. With no [decisions], its name says so. */
data class ComparisonLink(
    val name: String,
    val account: Long,
    val decisions: Set<Long>,
)

data class NoneOfOurs(
    val name: String,
    val decisions: Set<Long>,
)

data class NotTheSame(
    val record: Long,
    val transaction: Long,
    val decisions: Set<Long>,
)

/** A person ignored it if there are [decisions], and its own program if there is a [sourceReason]. */
data class IgnoredEvent(
    val record: Long,
    val decisions: Set<Long>,
    val sourceReason: String?,
)

data class AdoptedEvent(
    val record: Long,
    val decisions: Set<Long>,
)

/** A line of theirs that nothing of ours is looked for. [account] is what they call it. */
data class NotCompared(
    val record: Long,
    val line: Long,
    val account: String?,
    val reason: NotComparedReason,
)

enum class NotComparedReason {
    NOT_LINKED,
    NONE_OF_OURS,
    UNKNOWN_ASSET,

    /** A move between two of their accounts that we keep as one. */
    WITHIN_ACCOUNT,
}

/** One line of their record, or one leg of our transaction, for telling whether the money stayed in its link group. */
private class MovementSide(
    val group: Long?,
    val asset: Long?,
    val amount: BigDecimal,
    val exchanged: Boolean,
) {
    /**
     * Whether it is one end of a transfer with both ends in one group (Binance to Binance Earn), which only one of the two
     * programs may tell apart. A side of an exchange never is. So a fee isn't either, when the sign it is opposite to is only
     * that of the exchange it was charged on.
     */
    fun staysWithin(movement: List<MovementSide>): Boolean =
        !exchanged && movement.any { !it.exchanged && it.group == group && it.asset == asset && it.oppositeOf(this) }

    private fun oppositeOf(other: MovementSide): Boolean =
        if (amount < BigDecimal.ZERO) other.amount > BigDecimal.ZERO else amount > BigDecimal.ZERO && other.amount < BigDecimal.ZERO
}

/** What a person said about their events and ours. */
private class Said(
    /** The decisions saying that they agree, by their record and by our transaction. */
    val theirs: Map<Long, Set<Long>>,
    val ours: Map<Long, Set<Long>>,
    val notTheSame: List<NotTheSame>,
)

private class Saying(
    val other: Long,
    val same: Boolean,
    val decision: Long,
)

/** Every decision in force about a record or an older copy of it. The latest about a transaction holds. */
private suspend fun LedgerDatabase.saidAbout(
    state: ComparisonState,
    transactionOf: Map<Long, Long>,
): Said {
    val bothWays =
        read.decisionsQueries
            .sameEventsInForce()
            .awaitAsList()
            .flatMap {
                listOf(
                    it.record_id to Saying(it.other_record_id, it.same == 1L, it.decision_id),
                    it.other_record_id to Saying(it.record_id, it.same == 1L, it.decision_id),
                )
            }.groupBy({ it.first }, { it.second })
    val theirs = mutableMapOf<Long, MutableSet<Long>>()
    val ours = mutableMapOf<Long, MutableSet<Long>>()
    val notTheSame = mutableListOf<NotTheSame>()
    for (record in state.visible) {
        val byTransaction =
            state
                .lineage(record.id)
                .flatMap { bothWays[it].orEmpty() }
                .mapNotNull { saying -> transactionOf[saying.other]?.let { it to saying } }
                .groupBy({ it.first }, { it.second })
        for ([transaction, sayings] in byTransaction) {
            val same = sayings.maxBy { it.decision }.same
            val decisions = sayings.filter { it.same == same }.mapTo(mutableSetOf()) { it.decision }
            if (same) {
                theirs.getOrPut(record.id) { mutableSetOf() } += decisions
                ours.getOrPut(transaction) { mutableSetOf() } += decisions
            } else {
                notTheSame += NotTheSame(record.id, transaction, decisions)
            }
        }
    }
    return Said(theirs, ours, notTheSame)
}

private suspend fun LedgerDatabase.ignoredEvents(state: ComparisonState): List<IgnoredEvent> {
    val bySource =
        read.ledgerQueries
            .voidRecords()
            .awaitAsList()
            .associate { it.record_id to it.reason }
    val byPerson =
        read.decisionsQueries
            .voidsInForce()
            .awaitAsList()
            .groupBy({ it.record_id }, { it.decision_id })
    return state.visible.mapNotNull { record ->
        val decisions = state.lineage(record.id).flatMapTo(mutableSetOf()) { byPerson[it].orEmpty() }
        val reason = bySource[record.id]
        IgnoredEvent(record.id, decisions, reason).takeIf { decisions.isNotEmpty() || reason != null }
    }
}

/** Their lines that are compared, and why the rest aren't. */
private class TheirSide(
    val legs: List<ComparedLeg>,
    val left: List<NotCompared>,
)

private fun theirSide(
    state: ComparisonState,
    records: List<ComparisonRecord>,
    groups: Map<Long, Long>,
    agreements: Map<Long, Set<Long>>,
): TheirSide {
    val legs = mutableListOf<ComparedLeg>()
    val left = mutableListOf<NotCompared>()
    for (record in records) {
        val sides =
            record.lines.map { line ->
                MovementSide(line.comparisonAccount?.let(groups::get), line.asset, line.amount, line.exchanged)
            }
        val trade =
            record.lines.all { it.exchanged } || record.lines
                .mapNotNull { it.asset }
                .distinct()
                .size > 1
        record.lines.forEachIndexed { index, line ->
            fun leaveOut(reason: NotComparedReason) {
                left += NotCompared(record.id, line.id, line.accountName, reason)
            }
            val group = sides[index].group
            val asset = line.asset
            when {
                group == null && line.comparisonAccount in state.rejected -> {
                    leaveOut(NotComparedReason.NONE_OF_OURS)
                }

                group == null -> {
                    leaveOut(NotComparedReason.NOT_LINKED)
                }

                asset == null -> {
                    leaveOut(NotComparedReason.UNKNOWN_ASSET)
                }

                sides[index].staysWithin(sides) -> {
                    leaveOut(NotComparedReason.WITHIN_ACCOUNT)
                }

                else -> {
                    val agreed = agreements[record.id].orEmpty()
                    legs += ComparedLeg(line.id, record.id, group, asset, line.amount, record.time, trade, agreed)
                }
            }
        }
    }
    return TheirSide(legs, left)
}

/** Our legs on the linked accounts: all of them, and those that are compared. */
private class OurSide(
    val all: List<ComparedLeg>,
    val compared: List<ComparedLeg>,
)

private suspend fun LedgerDatabase.ourSide(
    groups: Map<Long, Long>,
    agreements: Map<Long, Set<Long>>,
): OurSide {
    val legs =
        read.reconciliationQueries
            .comparedLegs()
            .awaitAsList()
            .filter { it.account_id in groups }
    val sideOf =
        legs.associate {
            it.id to MovementSide(groups.getValue(it.account_id), it.asset_id, BigDecimal(it.amount), it.exchanged == 1L)
        }
    val sidesOf = legs.groupBy({ it.transaction_id }, { sideOf.getValue(it.id) })
    val linked =
        legs.map { leg ->
            ComparedLeg(
                leg.id,
                leg.transaction_id,
                groups.getValue(leg.account_id),
                leg.asset_id,
                BigDecimal(leg.amount),
                timeOf(leg.instant, leg.event_date),
                leg.assets > 1,
                agreements[leg.transaction_id].orEmpty(),
            )
        }
    return OurSide(linked, linked.filterNot { sideOf.getValue(it.id).staysWithin(sidesOf.getValue(it.movement)) })
}

/** Compares a comparison's records that count with our transactions on the linked accounts. */
suspend fun LedgerDatabase.compare(comparison: String): ComparisonReport {
    val id = requireNotNull(read.reconciliationQueries.comparisonId(comparison).awaitAsOneOrNull()) { "No comparison $comparison" }
    val state = this.comparisonState(id)
    val [groupOfTheirs, groupOfOurs] = linkGroups(state.links)
    val matched = read.reconciliationQueries.transactionRecords().awaitAsList()
    val said = this.saidAbout(state, matched.associate { it.record_id to it.transaction_id })
    val ignored = this.ignoredEvents(state)
    val voided = ignored.mapTo(mutableSetOf()) { it.record }
    val counted = state.visible.filter { it.id !in voided }
    val theirs = theirSide(state, counted, groupOfTheirs, said.theirs)
    val ours = this.ourSide(groupOfOurs, said.ours)
    val times = counted.map { it.time }
    val covered = times.minOrNull()?.let { it..times.max() }
    val refused = said.notTheSame.mapTo(mutableSetOf()) { it.record to it.transaction }
    val compared = pairComparison(theirs.legs, ours.compared, covered, ours.all, refused)

    // A transaction of nothing but this comparison's records was counted from them.
    val recordsOf = matched.groupBy({ it.transaction_id }, { it.record_id })
    val theirRecords = state.records.mapTo(mutableSetOf()) { it.id }
    val pairs =
        compared.pairs.map { pair ->
            pair.copy(countedFromTheirs = pair.ours.all { leg -> recordsOf[leg.movement].orEmpty().all { it in theirRecords } })
        }
    val named = state.records.flatMap { it.lines }.mapNotNullTo(mutableSetOf()) { it.comparisonAccount }
    return ComparisonReport(
        compared = compared.copy(pairs = pairs),
        unlinked = named.filter { it !in state.links && it !in state.rejected }.map { state.names.getValue(it) }.sorted(),
        links =
            state.links
                .flatMap { [account, linkedTo] ->
                    linkedTo.map { ComparisonLink(state.names.getValue(account), it, state.linkDecisions[account to it].orEmpty()) }
                }.sortedWith(compareBy({ it.name }, { it.account })),
        noneOfOurs =
            state.rejections
                .map { [account, decisions] -> NoneOfOurs(state.names.getValue(account), decisions) }
                .sortedBy { it.name },
        notTheSame = said.notTheSame,
        ignored = ignored,
        adopted =
            state.visible.mapNotNull { record ->
                state.adoptionsOf(record.id).takeIf { it.isNotEmpty() }?.let { AdoptedEvent(record.id, it) }
            },
        notCompared = theirs.left,
        covered = covered,
        sources =
            state.records
                .sortedByDescending { it.producedAt }
                .map { it.source }
                .distinct(),
    )
}
