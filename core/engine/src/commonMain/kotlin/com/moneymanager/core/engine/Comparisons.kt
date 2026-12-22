package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.TransactionIdentifier
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.time.Instant

/** The latest surviving source for each comparison. */
suspend fun MoneyManagerDatabase.currentComparisonSources(): Map<Long, Long> =
    this.reconciliationQueries
        .activeComparisonSources()
        .awaitAsList()
        .distinctBy { it.comparison_id }
        .associate { it.comparison_id to it.source_id }

internal class ComparisonLine(
    val id: Long,
    val record: Long,
    val comparisonAccount: Long?,
    val accountName: String?,
    val asset: Long?,
    val amount: BigDecimal,
    val exchanged: Boolean,
)

internal class ComparisonRecord(
    val id: Long,
    val source: Long,
    val producedAt: Instant,
    val time: Instant,
    val identifiers: Set<TransactionIdentifier>,
    val lines: List<ComparisonLine>,
) {
    /** What it says happened, to the second, so a newer export's copy of the same event can be told. */
    val content: List<String>
        get() = lines.map { "${it.accountName}|${it.asset}|${it.amount.plain()}" }.sorted()
}

/** What one comparison shows at the moment: its records that count, its links, and what a person decided about them. */
internal class ComparisonState(
    val comparison: Long,
    val records: List<ComparisonRecord>,
    /** The records the newest source covering their time has. */
    val visible: List<ComparisonRecord>,
    /** For a record that counts, the older records of the same event: what was decided about them holds for it. */
    val carried: Map<Long, List<Long>>,
    /** Their accounts and ours that are the same, by a person's decision, else by name. */
    val links: Map<Long, Set<Long>>,
    /** Their accounts a person said are none of ours. */
    val rejected: Set<Long>,
    private val adoptions: Map<Long, Long>,
) {
    /** The record and the older ones whose decisions it carries. */
    fun lineage(record: Long): List<Long> = listOf(record) + carried[record].orEmpty()

    /** The adoption in force for a record that counts, its own or an older copy's. */
    fun adoption(record: Long): Long? = adoptions[record] ?: carried[record].orEmpty().firstNotNullOfOrNull { adoptions[it] }
}

private fun timeOf(
    instant: String?,
    date: String,
): Instant = instant?.let(Instant::parse) ?: LocalDate.parse(date).atStartOfDayIn(TimeZone.UTC)

internal suspend fun MoneyManagerDatabase.comparisonState(comparison: Long): ComparisonState {
    val identifiers =
        matchingEvidenceQueries
            .allIdentifiers()
            .awaitAsList()
            .groupBy({ it.record_id }, { TransactionIdentifier(it.name, it.identifier_value) })
    val rows = reconciliationQueries.comparisonLines(comparison).awaitAsList()
    val records =
        rows.groupBy { it.record_id }.map { [id, lines] ->
            val first = lines.first()
            ComparisonRecord(
                id,
                first.source_id,
                Instant.parse(first.produced_at),
                timeOf(first.instant, first.event_date),
                identifiers[id].orEmpty().toSet(),
                lines.map {
                    ComparisonLine(
                        it.id,
                        id,
                        it.comparison_account_id,
                        it.comparison_account_name,
                        it.asset_id,
                        BigDecimal(it.amount),
                        it.exchanged == 1L,
                    )
                },
            )
        }
    val [visible, carried] = newestWins(records)
    val [links, rejected] = this.comparisonLinks(comparison)
    val adoptions =
        reconciliationQueries
            .adoptions()
            .awaitAsList()
            .associate { it.record_id to it.decision_id }
    return ComparisonState(comparison, records, visible, carried, links, rejected, adoptions)
}

/**
 * Each moment is decided by the newest source covering it, from its first event to its last. An older record of an event
 * the newer source also has is its copy, so what was decided about it holds for the newer one.
 */
internal fun newestWins(records: List<ComparisonRecord>): Pair<List<ComparisonRecord>, Map<Long, List<Long>>> {
    val bySource = records.groupBy { it.source }
    val coverage =
        bySource.map { [source, held] -> Triple(source, held.first().producedAt, held.minOf { it.time }..held.maxOf { it.time }) }
    val [visible, hidden] =
        records.partition { record ->
            coverage.none { [source, producedAt, covered] ->
                source != record.source && producedAt > record.producedAt && record.time in covered
            }
        }
    if (hidden.isEmpty()) return visible to emptyMap()

    // Keep each visible record's position: an identifier and an exact movement can each find a copy,
    // and the first visible eligible copy still wins.
    val indexed = visible.withIndex().toList()
    val byIdentifier =
        indexed
            .flatMap { record -> record.value.identifiers.map { it to record } }
            .groupBy({ it.first }, { it.second })
    val byMovement = indexed.groupBy { it.value.time.epochSeconds to it.value.content }
    val carried = mutableMapOf<Long, MutableList<Long>>()
    for (old in hidden) {
        val identifierCopies = old.identifiers.mapNotNull { byIdentifier[it]?.firstOrNull { new -> new.value.producedAt > old.producedAt } }
        val movementCopy = byMovement[old.time.epochSeconds to old.content]?.firstOrNull { it.value.producedAt > old.producedAt }
        val copy = (identifierCopies + listOfNotNull(movementCopy)).minByOrNull { it.index } ?: continue
        carried.getOrPut(copy.value.id) { mutableListOf() } += old.id
    }
    return visible to carried
}

/**
 * The links in force for each of a comparison's accounts. A link holds until a later "none of ours"; one with no link, not
 * refused, and the name of exactly one account of ours is taken to be that one. A link to a merged account follows the
 * merge.
 */
private suspend fun MoneyManagerDatabase.comparisonLinks(comparison: Long): Pair<Map<Long, Set<Long>>, Set<Long>> {
    val merges = entitiesQueries.activeMerges().awaitAsList().associate { it.entity_id to it.into_entity_id }
    val decisions = reconciliationQueries.comparisonAccountDecisions(comparison).awaitAsList().groupBy { it.comparison_account_id }
    val ours =
        entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .filter { it.id !in merges }
            .groupBy({ it.name }, { it.id })
    val links = mutableMapOf<Long, Set<Long>>()
    val rejected = mutableSetOf<Long>()
    for (account in reconciliationQueries.comparisonAccounts(comparison).awaitAsList()) {
        val decided = decisions[account.id].orEmpty()
        val none = decided.filter { it.linked == 0L }.maxOfOrNull { it.decision_id } ?: 0L
        val linked =
            decided.filter { it.linked == 1L && it.decision_id > none }.mapTo(mutableSetOf()) { followEntityMerge(it.account_id, merges) }
        when {
            linked.isNotEmpty() -> links[account.id] = linked
            none > 0L -> rejected += account.id
            else -> ours[account.name]?.singleOrNull()?.let { links[account.id] = setOf(it) }
        }
    }
    return links to rejected
}

/** Their accounts and ours joined by links, directly or through each other, each named by its lowest account of ours. */
internal fun linkGroups(links: Map<Long, Set<Long>>): Pair<Map<Long, Long>, Map<Long, Long>> {
    val parent = mutableMapOf<Long, Long>()

    fun find(account: Long): Long {
        var root = account
        while (parent.getValue(root) != root) root = parent.getValue(root)
        return root
    }
    for (account in links.values.flatten()) if (account !in parent) parent[account] = account
    for (ours in links.values) {
        ours.sorted().zipWithNext().forEach { [a, b] ->
            val [low, high] = listOf(find(a), find(b)).sorted()
            parent[high] = low
        }
    }
    val groupOfOurs = parent.keys.associateWith(::find)
    val groupOfTheirs = links.mapValues { [_, ours] -> groupOfOurs.getValue(ours.first()) }
    return groupOfTheirs to groupOfOurs
}

/** What a comparison and our accounts say, paired: see [pairComparison]. */
data class ComparisonReport(
    val compared: Compared,
    /** Their accounts nobody linked or refused, with no account of ours by that name: for a person to link. */
    val unlinked: List<String>,
    /** Their records that a person, or the source, said to ignore. */
    val ignored: List<Long>,
)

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

/** Compares a comparison's records that count with our transactions on the linked accounts. */
suspend fun MoneyManagerDatabase.compare(comparison: String): ComparisonReport {
    val id = requireNotNull(reconciliationQueries.comparisonId(comparison).awaitAsOneOrNull()) { "No comparison $comparison" }
    val state = this.comparisonState(id)
    val [groupOfTheirs, groupOfOurs] = linkGroups(state.links)
    val decided = this.decisionsInForce().records
    val sourceVoids = ledgerQueries.voidRecords().awaitAsList().associate { it.record_id to it.reason }
    val transactionOf = reconciliationQueries.transactionRecords().awaitAsList().associate { it.record_id to it.transaction_id }

    fun voided(record: Long) = record in sourceVoids || state.lineage(record).any { decided[it]?.void != null }
    val agreements = mutableMapOf<Long, MutableSet<Long>>()
    val ourAgreements = mutableMapOf<Long, MutableSet<Long>>()
    val refused = mutableSetOf<Pair<Long, Long>>()
    for (record in state.visible) {
        for (theirs in state.lineage(record.id)) {
            val said =
                decided[theirs]
                    ?.sameEvent
                    .orEmpty()
                    .entries
                    .map { it.key to it.value } +
                    decided.entries.mapNotNull { [other, decisions] -> decisions.sameEvent[theirs]?.let { other to it } }
            for ([other, decision] in said.groupBy({ it.first }, { it.second }).mapValues { [_, all] -> all.maxBy { it.decision } }) {
                val transaction = transactionOf[other] ?: continue
                if (decision.value) {
                    agreements.getOrPut(record.id) { mutableSetOf() } += decision.decision
                    ourAgreements.getOrPut(transaction) { mutableSetOf() } += decision.decision
                } else {
                    refused += record.id to transaction
                }
            }
        }
    }

    val counted = state.visible.filter { !voided(it.id) }
    val theirs =
        counted.flatMap { record ->
            val sides =
                record.lines.map { line ->
                    MovementSide(line.comparisonAccount?.let(groupOfTheirs::get), line.asset, line.amount, line.exchanged)
                }
            val trade =
                record.lines.all { it.exchanged } || record.lines
                    .mapNotNull { it.asset }
                    .distinct()
                    .size > 1
            record.lines.mapIndexedNotNull { index, line ->
                val group = sides[index].group ?: return@mapIndexedNotNull null
                val asset = line.asset ?: return@mapIndexedNotNull null
                if (sides[index].staysWithin(sides)) return@mapIndexedNotNull null
                ComparedLeg(line.id, record.id, group, asset, line.amount, record.time, trade, agreements[record.id].orEmpty())
            }
        }
    val legs = reconciliationQueries.comparedLegs().awaitAsList().filter { it.account_id in groupOfOurs }
    val sideOf =
        legs.associate {
            it.id to MovementSide(groupOfOurs.getValue(it.account_id), it.asset_id, BigDecimal(it.amount), it.exchanged == 1L)
        }
    val sidesOf = legs.groupBy({ it.transaction_id }, { sideOf.getValue(it.id) })
    val linked =
        legs.map { leg ->
            ComparedLeg(
                leg.id,
                leg.transaction_id,
                groupOfOurs.getValue(leg.account_id),
                leg.asset_id,
                BigDecimal(leg.amount),
                timeOf(leg.instant, leg.event_date),
                leg.assets > 1,
                ourAgreements[leg.transaction_id].orEmpty(),
            )
        }
    val ours = linked.filterNot { sideOf.getValue(it.id).staysWithin(sidesOf.getValue(it.movement)) }
    val times = counted.map { it.time }
    val compared = pairComparison(theirs, ours, times.minOrNull()?.let { it..times.max() }, linked, refused)
    val named =
        state.records
            .flatMap { it.lines }
            .mapNotNull { line -> line.comparisonAccount?.let { it to line.accountName } }
            .toMap()
    return ComparisonReport(
        compared,
        named
            .filterKeys { it !in state.links && it !in state.rejected }
            .values
            .filterNotNull()
            .distinct()
            .sorted(),
        state.visible.filter { voided(it.id) }.map { it.id },
    )
}

/** Their account is this one of ours. Several links are several decisions, each undone by itself. */
suspend fun MoneyManagerDatabase.linkComparisonAccount(
    comparison: String,
    name: String,
    account: Long,
    at: Instant,
): Long {
    val theirs = this.comparisonAccount(comparison, name)
    require(entitiesQueries.entitiesOfKind("ACCOUNT").awaitAsList().any { it.id == account }) { "No account $account" }
    return decide(at, emptyList()) { change ->
        newUntargetedDecision(change).also { reconciliationQueries.linkComparisonAccount(it, theirs, account) }
    }
}

/** Their account is none of ours, so it is not compared, and never taken to be one of ours by its name. */
suspend fun MoneyManagerDatabase.rejectComparisonAccount(
    comparison: String,
    name: String,
    at: Instant,
): Long {
    val theirs = this.comparisonAccount(comparison, name)
    return decide(at, emptyList()) { change ->
        newUntargetedDecision(change).also { reconciliationQueries.rejectComparisonAccount(it, theirs) }
    }
}

/** We lack this event of a comparison, so its records count as claims, with our accounts through the links. */
suspend fun MoneyManagerDatabase.adopt(
    record: Long,
    at: Instant,
): Long {
    val comparison =
        requireNotNull(reconciliationQueries.comparisonOfRecord(record).awaitAsOneOrNull()) { "Only an event of a comparison is adopted" }
    require(this.comparisonState(comparison).visible.any { it.id == record }) { "A newer source of the comparison decides that moment" }
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { reconciliationQueries.adoptComparisonRecord(it) }
    }
}

private suspend fun MoneyManagerDatabase.comparisonAccount(
    comparison: String,
    name: String,
): Long {
    val id = requireNotNull(reconciliationQueries.comparisonId(comparison).awaitAsOneOrNull()) { "No comparison $comparison" }
    return requireNotNull(reconciliationQueries.comparisonAccountId(id, name).awaitAsOneOrNull()) { "$comparison has no account $name" }
}

private suspend fun MoneyManagerDatabase.newUntargetedDecision(change: Long): Long {
    this.decisionsQueries.insertDecision(change)
    return this.ledgerQueries.lastId().awaitAsOne()
}

/** The adopted records of every comparison that count, and, for each of their lines, the account of ours it is about. */
internal class Adoptions(
    val records: Set<Long>,
    val accounts: Map<Long, Long>,
    val carried: Map<Long, List<Long>>,
)

internal suspend fun MoneyManagerDatabase.adoptions(): Adoptions {
    val records = mutableSetOf<Long>()
    val accounts = mutableMapOf<Long, Long>()
    val carried = mutableMapOf<Long, List<Long>>()
    val merges = entitiesQueries.activeMerges().awaitAsList().associate { it.entity_id to it.into_entity_id }
    val chosen =
        reconciliationQueries
            .lineAccountsInForce()
            .awaitAsList()
            .associate { it.record_line_id to followEntityMerge(it.account_id, merges) }
    for (comparison in reconciliationQueries.allComparisons().awaitAsList()) {
        val state = this.comparisonState(comparison.id)
        for (record in state.visible.filter { state.adoption(it.id) != null }) {
            records += record.id
            carried[record.id] = state.carried[record.id].orEmpty()
            for (line in record.lines) {
                (chosen[line.id] ?: line.comparisonAccount?.let { state.links[it]?.singleOrNull() })?.let { accounts[line.id] = it }
            }
        }
    }
    return Adoptions(records, accounts, carried)
}

/** Which of our accounts an adopted line is about, where its account of theirs has no single link. */
suspend fun MoneyManagerDatabase.chooseAdoptedAccount(
    line: Long,
    account: Long,
    at: Instant,
): Long {
    val record = this.decisionsQueries.lineRecord(line).awaitAsOne()
    requireNotNull(reconciliationQueries.comparisonOfRecord(record).awaitAsOneOrNull()) {
        "Only a line of a comparison is chosen an account"
    }
    require(entitiesQueries.entitiesOfKind("ACCOUNT").awaitAsList().any { it.id == account }) { "No account $account" }
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { reconciliationQueries.chooseLineAccount(it, line, account) }
    }
}
