package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.observationmatcher.plain
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.time.Instant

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
    /** Their account's name, by its id. */
    val names: Map<Long, String>,
    /** The decisions of each link, by their account and ours. A link by name has none. */
    val linkDecisions: Map<Pair<Long, Long>, Set<Long>>,
    /** The decisions saying that their account is none of ours. */
    val rejections: Map<Long, Set<Long>>,
    private val adoptions: Map<Long, List<Long>>,
) {
    /** The record and the older ones whose decisions it carries. */
    fun lineage(record: Long): List<Long> = listOf(record) + carried[record].orEmpty()

    /** The adoptions in force for a record that counts, its own or an older copy's. */
    fun adoptionsOf(record: Long): Set<Long> = lineage(record).flatMapTo(mutableSetOf()) { adoptions[it].orEmpty() }

    /** The records that count as ours: those of the adopted events, with their older copies. */
    fun countedRecords(): Set<Long> = visible.filter { adoptionsOf(it.id).isNotEmpty() }.flatMapTo(mutableSetOf()) { lineage(it.id) }
}

internal fun timeOf(
    instant: String?,
    date: String,
): Instant = instant?.let(Instant::parse) ?: LocalDate.parse(date).atStartOfDayIn(TimeZone.UTC)

internal suspend fun LedgerDatabase.comparisonState(comparison: Long): ComparisonState = comparisonState(comparison, comparisonShared())

/** The state of every comparison. */
internal suspend fun LedgerDatabase.comparisonStates(): List<ComparisonState> {
    val comparisons = read.reconciliationQueries.allComparisons().awaitAsList()
    if (comparisons.isEmpty()) return emptyList()
    val shared = comparisonShared()
    return comparisons.map { comparisonState(it.id, shared) }
}

/** What the state of every comparison asks of all records, whichever it is, so it is read once for all of them. */
private class ComparisonShared(
    val identifiers: Map<Long, List<TransactionIdentifier>>,
    val adoptions: Map<Long, List<Long>>,
)

private suspend fun LedgerDatabase.comparisonShared() =
    ComparisonShared(
        read.matchingEvidenceQueries
            .allIdentifiers()
            .awaitAsList()
            // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
            .groupBy({ it.record_id }, { TransactionIdentifier(it.name, it.identifier_value) }),
        read.reconciliationQueries
            .adoptions()
            .awaitAsList()
            .groupBy({ it.record_id }, { it.decision_id }),
    )

private suspend fun LedgerDatabase.comparisonState(
    comparison: Long,
    shared: ComparisonShared,
): ComparisonState {
    val rows = read.reconciliationQueries.comparisonLines(comparison).awaitAsList()
    val records =
        rows.groupBy { it.record_id }.map { [id, lines] ->
            val first = lines.first()
            ComparisonRecord(
                id,
                first.source_id,
                Instant.parse(first.produced_at),
                timeOf(first.instant, first.event_date),
                shared.identifiers[id].orEmpty().toSet(),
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
    val links = this.comparisonLinks(comparison)
    return ComparisonState(
        comparison,
        records,
        visible,
        carried,
        links.ours,
        links.rejections.keys,
        links.names,
        links.decisions,
        links.rejections,
        shared.adoptions,
    )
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

private class ComparisonLinks(
    val names: Map<Long, String>,
    val ours: Map<Long, Set<Long>>,
    val decisions: Map<Pair<Long, Long>, Set<Long>>,
    val rejections: Map<Long, Set<Long>>,
)

/**
 * The links in force for each of a comparison's accounts. A link holds until a later "none of ours"; one with no link, not
 * refused, and the name of exactly one account of ours is taken to be that one. A link to a merged account follows the
 * merge.
 */
private suspend fun LedgerDatabase.comparisonLinks(comparison: Long): ComparisonLinks {
    val merges =
        read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    val decisions =
        read.reconciliationQueries
            .comparisonAccountDecisions(comparison)
            .awaitAsList()
            .groupBy { it.comparison_account_id }
    // One that only a removed source named is in no list, as after an undo, so its name links nothing.
    val gone =
        read.entitiesQueries
            .removedOnlyAccounts()
            .awaitAsList()
            .toSet()
    val ours =
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .filter { it.id !in merges && it.id !in gone }
            .groupBy({ it.name }, { it.id })
    val links = mutableMapOf<Long, Set<Long>>()
    val linkDecisions = mutableMapOf<Pair<Long, Long>, MutableSet<Long>>()
    val rejections = mutableMapOf<Long, Set<Long>>()
    val accounts = read.reconciliationQueries.comparisonAccounts(comparison).awaitAsList()
    for (account in accounts) {
        val decided = decisions[account.id].orEmpty()
        val none = decided.filter { it.linked == 0L }
        val last = none.maxOfOrNull { it.decision_id } ?: 0L
        val linked = decided.filter { it.linked == 1L && it.decision_id > last }
        for (link in linked) {
            linkDecisions.getOrPut(account.id to followEntityMerge(link.account_id, merges)) { mutableSetOf() } += link.decision_id
        }
        when {
            linked.isNotEmpty() -> links[account.id] = linked.mapTo(mutableSetOf()) { followEntityMerge(it.account_id, merges) }
            none.isNotEmpty() -> rejections[account.id] = none.mapTo(mutableSetOf()) { it.decision_id }
            else -> ours[account.name]?.singleOrNull()?.let { links[account.id] = setOf(it) }
        }
    }
    return ComparisonLinks(accounts.associate { it.id to it.name }, links, linkDecisions, rejections)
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

/**
 * Their account is this one of ours, which may be one that is named for the first time. Several links are several
 * decisions, each undone by itself.
 */
suspend fun LedgerDatabase.linkComparisonAccount(
    comparison: String,
    name: String,
    account: AnswerAccount,
    at: ChangeStamp,
): Long {
    require(account != AnswerAccount.Unknown) { "Choose the account that theirs is" }
    val theirs = this.comparisonAccount(comparison, name)
    if (account is AnswerAccount.Known) requireKind(account.account, EntityKind.ACCOUNT)
    val write: suspend (Long) -> Long = { change ->
        val ours = accountOfAnswer(account, change, at)
        newUntargetedDecision(change).also { write.reconciliationQueries.linkComparisonAccount(it, theirs, ours) }
    }
    val quiet = account is AnswerAccount.Known && linkOnlyCompares(comparison)
    return if (quiet) decideShown(at, emptyList(), write) else decide(at, emptyList(), write)
}

/** Their account is none of ours, so it is not compared, and never taken to be one of ours by its name. */
suspend fun LedgerDatabase.rejectComparisonAccount(
    comparison: String,
    name: String,
    at: ChangeStamp,
): Long {
    val theirs = this.comparisonAccount(comparison, name)
    val write: suspend (Long) -> Long = { change ->
        newUntargetedDecision(change).also { write.reconciliationQueries.rejectComparisonAccount(it, theirs) }
    }
    return if (linkOnlyCompares(comparison)) decideShown(at, emptyList(), write) else decide(at, emptyList(), write)
}

/** We lack this event of a comparison, so its records count as claims, with our accounts through the links. */
suspend fun LedgerDatabase.adopt(
    record: Long,
    at: ChangeStamp,
): Long {
    val comparison =
        requireNotNull(read.reconciliationQueries.comparisonOfRecord(record).awaitAsOneOrNull()) {
            "Only an event of a comparison is adopted"
        }
    require(record in shownEvents(comparison)) { "A newer source of the comparison decides that moment" }
    return decide(at, listOf(record)) { change ->
        newDecision(change, record).also { write.reconciliationQueries.adoptComparisonRecord(it) }
    }
}

private suspend fun LedgerDatabase.comparisonAccount(
    comparison: String,
    name: String,
): Long {
    val id = requireNotNull(read.reconciliationQueries.comparisonId(comparison).awaitAsOneOrNull()) { "No comparison $comparison" }
    return requireNotNull(read.reconciliationQueries.comparisonAccountId(id, name).awaitAsOneOrNull()) {
        "$comparison has no account $name"
    }
}

private suspend fun LedgerDatabase.newUntargetedDecision(change: Long): Long {
    this.write.decisionsQueries.insertDecision(change)
    return this.read.ledgerQueries
        .lastId()
        .awaitAsOne()
}

/** The adopted records of every comparison that count, and, for each of their lines, the account of ours it is about. */
internal class Adoptions(
    val records: Set<Long>,
    val accounts: Map<Long, Long>,
    val carried: Map<Long, List<Long>>,
)

internal suspend fun LedgerDatabase.adoptions(): Adoptions {
    val comparisons = read.reconciliationQueries.comparisonsWithAdoptions().awaitAsList()
    if (comparisons.isEmpty()) return Adoptions(emptySet(), emptyMap(), emptyMap())
    val records = mutableSetOf<Long>()
    val accounts = mutableMapOf<Long, Long>()
    val carried = mutableMapOf<Long, List<Long>>()
    val merges =
        read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    val chosen =
        read.reconciliationQueries
            .lineAccountsInForce()
            .awaitAsList()
            .associate { it.record_line_id to followEntityMerge(it.account_id, merges) }
    for (comparison in comparisons) {
        val state = this.comparisonState(comparison)
        for (record in state.visible.filter { state.adoptionsOf(it.id).isNotEmpty() }) {
            records += record.id
            carried[record.id] = state.carried[record.id].orEmpty()
            for (line in record.lines) {
                (chosen[line.id] ?: line.comparisonAccount?.let { state.links[it]?.singleOrNull() })?.let { accounts[line.id] = it }
            }
        }
    }
    return Adoptions(records, accounts, carried)
}
