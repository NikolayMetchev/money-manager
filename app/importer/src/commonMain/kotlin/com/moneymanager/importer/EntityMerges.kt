package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.ownFirst
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Standing
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import kotlin.math.abs

/** What became of asking to merge two entities. */
sealed interface MergeOutcome {
    /** The decision, which undoing the merge withdraws. */
    data class Merged(
        val decision: Long,
    ) : MergeOutcome

    /**
     * The two met in these transactions: a payment between them would be from an account to itself, a trade of an asset
     * for itself. They may not be one after all.
     */
    data class Refused(
        val transactions: List<Long>,
    ) : MergeOutcome
}

/**
 * Merges an entity into another of the same kind, as one decision. Nothing moves: records of it are still recognised as
 * it, and their lines follow the merge. Undoing it is [withdrawDecision].
 */
suspend fun MoneyManagerDatabase.mergeEntity(
    entity: Long,
    into: Long,
    at: ChangeStamp,
): MergeOutcome {
    require(entity != into) { "An entity can't be merged into itself" }
    val kind = kindOf(entity)
    require(kind == kindOf(into)) { "Only two of one kind can be merged" }
    settleWaiting()
    val met = transactionsMergingWouldJoin(entity, into)
    if (met.isNotEmpty()) return MergeOutcome.Refused(met)
    return MergeOutcome.Merged(entityEdit(at) { change -> entityDecision(change) { this.decisionsQueries.mergeEntity(it, entity, into) } })
}

/** Says that two entities are not one, so the app stops suggesting it. */
suspend fun MoneyManagerDatabase.refuseSameEntity(
    first: Long,
    second: Long,
    at: ChangeStamp,
): Long {
    require(first != second && kindOf(first) == kindOf(second)) { "Two entities of one kind are needed" }
    return entityEdit(at) { change ->
        entityDecision(change) { this.decisionsQueries.refuseSameEntity(it, minOf(first, second), maxOf(first, second)) }
    }
}

/** Why two accounts could be one. */
enum class SameAccountReason {
    /** The same two names keep matching: records would be one event if they were one account. */
    KEEP_MATCHING,

    /** A name of one is nearly the same as a name of the other. */
    NEARLY_SAME_NAME,
}

data class AccountSuggestion(
    val first: Long,
    val second: Long,
    val reason: SameAccountReason,
    /** The records that were matched as one event and set aside, for [SameAccountReason.KEEP_MATCHING]. */
    val records: List<Long> = emptyList(),
)

/**
 * Which accounts could be one. An answer is a decision, yes ([mergeEntity]) or no ([refuseSameEntity]), so the same question
 * isn't asked again. Two that met in one transaction are never suggested, as they can't be merged.
 */
internal suspend fun MoneyManagerDatabase.accountSuggestions(worked: WorkedOut): List<AccountSuggestion> {
    val merges = activeMerges()
    val refused =
        this.decisionsQueries
            .notSameEntities()
            .awaitAsList()
            .map { pair(it.entity_id, it.other_entity_id, merges) }
            .toSet()
    val suggestions = mutableMapOf<Pair<Long, Long>, AccountSuggestion>()
    for ([pair, records] in keptMatching(worked, merges)) {
        suggestions[pair] = AccountSuggestion(pair.first, pair.second, SameAccountReason.KEEP_MATCHING, records)
    }
    val names =
        this.entitiesQueries
            .entityNameKeys(EntityKind.ACCOUNT.name)
            .awaitAsList()
            .map { followEntityMerge(it.entity_id, merges) to it.name_key }
            .distinct()
    for (pair in nearlySameNames(names)) {
        if (pair !in suggestions) suggestions[pair] = AccountSuggestion(pair.first, pair.second, SameAccountReason.NEARLY_SAME_NAME)
    }
    return suggestions.values
        .filter { pair(it.first, it.second, merges) !in refused }
        .filter { transactionsBetween(EntityKind.ACCOUNT, it.first, it.second, merges).isEmpty() }
        .sortedWith(ACCOUNT_ORDER)
}

/** What a list shows of an entity: those merged into it add their names, identifiers and owners to its own. */
data class EntityDetails(
    val id: Long,
    val kind: EntityKind,
    val name: String,
    val names: List<String>,
    /** Identifier type and value. */
    val identifiers: List<Pair<String, String>>,
    /** The people who own the account, each the one they were merged into. */
    val owners: List<Long>,
    /** The entities merged into this one, directly or not. */
    val merged: List<Long>,
    /** Of what it has only one of, its own, else that of one merged into it. */
    val location: Long? = null,
    val feeAccount: Long? = null,
    val details: Map<String, String> = emptyMap(),
)

/**
 * The entities of a kind as lists show them: only the ones that stay after merges, without the fee accounts that wait for
 * a merge to be undone.
 */
suspend fun MoneyManagerDatabase.entities(kind: EntityKind): List<EntityDetails> {
    val merges = activeMerges()
    val settings = settingsInForce()
    return listedEntities(kind).map { detailsOf(it.first, merges, settings) }
}

/** The id and name of each entity of a kind that lists show. */
internal suspend fun MoneyManagerDatabase.listedEntities(kind: EntityKind): List<Pair<Long, String>> {
    val merges = activeMerges()
    val idle =
        this.entitiesQueries
            .idleFeeAccounts()
            .awaitAsList()
            .toSet()
    val removedOnly =
        this.entitiesQueries
            .removedOnlyAccounts()
            .awaitAsList()
            .toSet()
    return this.entitiesQueries
        .entitiesOfKind(kind.name)
        .awaitAsList()
        .filter { it.id !in merges && it.id !in idle && it.id !in removedOnly }
        .map { it.id to it.name }
}

suspend fun MoneyManagerDatabase.entityDetails(entity: Long): EntityDetails = detailsOf(entity, activeMerges(), settingsInForce())

private suspend fun MoneyManagerDatabase.detailsOf(
    entity: Long,
    merges: Map<Long, Long>,
    settings: SettingsInForce,
): EntityDetails {
    val target = followEntityMerge(entity, merges)
    val members = membersOf(target, merges)
    val queries = this.entitiesQueries
    val types = mutableMapOf<Long, String>()
    val kind = kindOf(target)
    for (type in queries.entityIdentifierTypes(kind.name).awaitAsList()) types[type.id] = type.name
    return EntityDetails(
        target,
        kind,
        queries.entityName(target).awaitAsOne(),
        members.flatMap { queries.namesOf(it).awaitAsList() }.distinctBy { it.name_key }.map { it.name },
        members
            .flatMap { queries.identifiersOf(it).awaitAsList() }
            .map { types.getValue(it.type_id) to it.identifier_value }
            .distinct(),
        members
            .flatMap { queries.ownersOf(it).awaitAsList() }
            .map { followEntityMerge(it.person_id, merges) }
            .distinct()
            .sorted(),
        (members - target).sorted(),
        settings.locations[target],
        settings.feeAccounts[target],
        members
            .flatMap { member ->
                this.attributesQueries
                    .entityAttributes(member)
                    .awaitAsList()
                    .map { member to (it.type to it.value_) }
            }.groupBy { it.second.first }
            .mapValues { [_, said] -> said.map { it.first to it.second.second }.ownFirst(merges).getValue(target) },
    )
}

internal suspend fun MoneyManagerDatabase.activeMerges(): Map<Long, Long> =
    this.entitiesQueries
        .activeMerges()
        .awaitAsList()
        .associate { it.entity_id to it.into_entity_id }

private fun membersOf(
    target: Long,
    merges: Map<Long, Long>,
): List<Long> = listOf(target) + merges.keys.filter { followEntityMerge(it, merges) == target }

private fun pair(
    first: Long,
    second: Long,
    merges: Map<Long, Long>,
): Pair<Long, Long> {
    val [a, b] = listOf(followEntityMerge(first, merges), followEntityMerge(second, merges)).sorted()
    return a to b
}

/** The transactions that would be from an entity to itself if the two were one. Refused if they are one already. */
internal suspend fun MoneyManagerDatabase.transactionsMergingWouldJoin(
    entity: Long,
    into: Long,
): List<Long> {
    val merges = activeMerges()
    require(followEntityMerge(into, merges) != followEntityMerge(entity, merges)) { "They are already one" }
    return transactionsBetween(kindOf(entity), entity, into, merges)
}

/** The transactions in which the two entities, and those merged into them, both have a leg. */
private suspend fun MoneyManagerDatabase.transactionsBetween(
    kind: EntityKind,
    first: Long,
    second: Long,
    merges: Map<Long, Long>,
): List<Long> {
    val left = membersOf(followEntityMerge(first, merges), merges)
    val right = membersOf(followEntityMerge(second, merges), merges)
    val queries = this.entitiesQueries
    return when (kind) {
        EntityKind.ACCOUNT -> {
            queries.accountTransactions(left).awaitAsList().intersect(queries.accountTransactions(right).awaitAsList().toSet())
        }

        EntityKind.ASSET -> {
            queries.assetTransactions(left).awaitAsList().intersect(queries.assetTransactions(right).awaitAsList().toSet())
        }

        EntityKind.PERSON -> {
            emptySet()
        }
    }.sorted()
}

/**
 * Pairs of accounts that kept matching as one: records were matched as one event, and one claims account X where another's
 * own line is Y, for the same amount. X got nothing of it: the event was set aside, or X was taken to be Y this once.
 * Merging X into Y would make them agree.
 */
private fun keptMatching(
    worked: WorkedOut,
    merges: Map<Long, Long>,
): Map<Pair<Long, Long>, List<Long>> {
    val met = mutableMapOf<Pair<Long, Long>, MutableList<List<Long>>>()
    for (conclusion in worked.conclusions.filter { it.setAside == null || it.setAside == SIDES_DISAGREE }) {
        val lines = conclusion.records.flatMap { record -> record.lines.map { record.id to it } }
        val own = lines.filter { it.second.standing == Standing.Own }
        val moved = own.map { it.second.movement } + conclusion.movements
        val owned = moved.mapNotNull { it.accountId }.map { followEntityMerge(it, merges) }.toSet()
        val pairs = mutableSetOf<Pair<Long, Long>>()
        for ([record, claim] in lines.filter { it.second.mayNameAnother }) {
            val claimed =
                claim.movement.accountId
                    ?.let { followEntityMerge(it, merges) }
                    ?.takeIf { it !in owned } ?: continue
            for ([other, line] in own) {
                val ownAccount = line.movement.accountId?.let { followEntityMerge(it, merges) } ?: continue
                if (other != record && line.movement.sameAssetAndAmount(claim.movement)) pairs.add(pair(claimed, ownAccount, merges))
            }
        }
        for (found in pairs) met.getOrPut(found) { mutableListOf() }.add(conclusion.records.map { it.id })
    }
    return met.filterValues { it.size > 1 }.mapValues {
        it.value
            .flatten()
            .distinct()
            .sorted()
    }
}

/** Whether [keptMatching] could find a pair in the event of these records, told from their lines alone. */
internal fun mayKeepMatching(
    records: List<Record>,
    merges: Map<Long, Long>,
): Boolean {
    if (records.size < 2) return false
    val own = records.flatMap { record -> record.lines.filter { it.standing == Standing.Own }.map { record.id to it.movement } }
    val owned = own.mapNotNull { it.second.accountId }.map { followEntityMerge(it, merges) }.toSet()
    return records.any { record ->
        record.lines.filter { it.mayNameAnother }.any { claim ->
            val claimed = claim.movement.accountId?.let { followEntityMerge(it, merges) }
            claimed != null && claimed !in owned &&
                own.any { [other, movement] -> other != record.id && movement.sameAssetAndAmount(claim.movement) }
        }
    }
}

/** A fee names no account: it goes to the fee account of the one that was charged. */
private val Line.mayNameAnother: Boolean get() = standing == Standing.Claimed && through.isEmpty() && feeOf == null

/**
 * Pairs of accounts with names that differ only in spacing and punctuation, or by one letter. Names that are the same are
 * left alone: two people called Jo Bloggs each have an account.
 */
internal fun nearlySameNames(names: List<Pair<Long, String>>): Set<Pair<Long, Long>> {
    val byVariant = mutableMapOf<String, MutableSet<Pair<Long, String>>>()
    for (name in names) {
        val compact = compact(name.second)
        if (compact.length < MIN_COMPARED_LENGTH) continue
        for (variant in deletions(compact)) byVariant.getOrPut(variant) { mutableSetOf() }.add(name)
    }
    val pairs = mutableSetOf<Pair<Long, Long>>()
    for (group in byVariant.values) {
        val list = group.toList()
        for (i in list.indices) {
            for (j in i + 1 until list.size) {
                val [a, b] = listOf(list[i], list[j])
                if (a.first == b.first || a.second == b.second) continue
                if (withinOneEdit(compact(a.second), compact(b.second))) pairs.add(minOf(a.first, b.first) to maxOf(a.first, b.first))
            }
        }
    }
    return pairs
}

private const val MIN_COMPARED_LENGTH = 5

private fun compact(key: String): String = key.filter { it.isLetterOrDigit() }

private fun deletions(text: String): Set<String> = setOf(text) + text.indices.map { text.removeRange(it, it + 1) }

private fun withinOneEdit(
    a: String,
    b: String,
): Boolean {
    if (a == b) return true
    if (abs(a.length - b.length) > 1) return false
    val [short, long] = if (a.length <= b.length) listOf(a, b) else listOf(b, a)
    var i = 0
    while (i < short.length && short[i] == long[i]) i++
    return if (short.length == long.length) {
        short.substring(i + 1) == long.substring(i + 1)
    } else {
        short.substring(i) == long.substring(i + 1)
    }
}

private fun Movement.sameAssetAndAmount(other: Movement): Boolean =
    (if (assetId != null && other.assetId != null) assetId == other.assetId else asset == other.asset) &&
        amount.compareTo(other.amount) == 0
