package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.TransactionIdentifier

// Matching only what a change can reach (import-engine/README.md, "Matching everything, or only what changed"). The answer is
// that of matching everything, as long as whatever a step of matching asks about two records is one of the relations here.

/** How the records were matched before a change: what they were, which were one event, and what was asked about them. */
internal class Baseline(
    val records: List<Record>,
    val groups: List<List<Long>>,
    val suggestions: List<MatchSuggestion>,
    /** What [records] were read from, to read again only what changed. */
    val loaded: LoadedRecords? = null,
)

/** What is stored of the last matching, or null if nothing there can be relied on, as after a location changed. */
internal suspend fun MoneyManagerDatabase.baseline(): Baseline? {
    if (suggestionsQueries.suggestionsAreOutdated().awaitAsOne()) return null
    val transactions = ledgerQueries.matchedRecords().awaitAsList().groupBy({ it.transaction_id }, { it.record_id })
    val aside =
        ledgerQueries
            .setAsideRecords()
            .awaitAsList()
            .filter { it.reason in WORKED_OUT_SET_ASIDE }
            .groupBy({ it.event_record_id }, { it.record_id })
    val loaded = loadRecords()
    return Baseline(loaded.records, transactions.values + aside.values, suggestions().matches, loaded)
}

/** The baseline that the next change of one request starts from, once [matched] is what [records] were matched as. */
internal fun baselineOf(
    records: List<Record>,
    matched: Matched,
    loaded: LoadedRecords? = null,
): Baseline =
    Baseline(
        records,
        matched.groups.map { group -> group.map { it.id } },
        matched.suggestions.map { suggestion ->
            MatchSuggestion(suggestion.kind, suggestion.records.map { it.id }, suggestion.difference)
        },
        loaded,
    )

/**
 * What matching everything would give, matching again only what a change from [before] can reach and keeping the rest. Null
 * if it reaches so much that matching everything is as quick, or if the baseline doesn't cover what is left.
 */
internal fun matchReached(
    before: Baseline,
    records: List<Record>,
    /** The most records worth matching apart. */
    most: Int = records.size / 2,
): Matched? {
    val reached = reach(before, records, most) ?: return null
    val byId = records.associateBy { it.id }
    val kept =
        before.groups
            .filter { group -> group.none { it in reached } }
            .map { group -> group.map { byId[it] ?: return null }.sortedWith(MATCHING_ORDER) }
    val matched = matchAll(records.filter { it.id in reached }, records)
    val suggestions =
        before.suggestions
            .filter { suggestion -> suggestion.records.none { it in reached } }
            .map { suggestion ->
                Suggestion(suggestion.kind, suggestion.records.map { byId[it] ?: return null }, suggestion.difference)
            }
    return Matched(matched.groups + kept, matched.suggestions + suggestions)
}

/**
 * The records that a change can reach: those that are new, gone or read differently, those that what matching asks of all
 * records at once now answers differently, those that no stored event holds, and then every record that any step could pair
 * with one of these, or that was one event or one question with one, until nothing is added. Records that are
 * gone are among them, so that nothing is kept of them. Null once there are more than [most].
 */
internal fun reach(
    before: Baseline,
    records: List<Record>,
    most: Int,
): Set<Long>? {
    val old = before.records.associateBy { it.id }
    val new = records.associateBy { it.id }
    val together = mutableMapOf<Long, MutableList<List<Long>>>()
    for (group in before.groups + before.suggestions.map { it.records }) {
        group.forEach { together.getOrPut(it) { mutableListOf() }.add(group) }
    }
    val grouped = before.groups.flatMapTo(mutableSetOf()) { it }
    val changed = (old.keys + new.keys).filter { old[it] != new[it] }
    val seeds = changed.toMutableSet()
    new.keys.filterTo(seeds) { it !in grouped }
    val was = Whole(before.records)
    val now = Whole(records)
    seeds += seedsOfCoverage(was, now, records)
    seeds += seedsOfStatements(was, now, records)
    if (seeds.size > most) return null
    // A changed record is looked from as it was too, so that what it could be paired with no longer is reached.
    val nodes = records.flatMap(Record::matchedParts) + changed.mapNotNull(old::get).flatMap(Record::matchedParts)
    val relations = Relations(nodes, was, now)
    val positions = nodes.indices.groupBy { nodes[it].id }
    val reached = mutableSetOf<Long>()
    val pending = ArrayDeque<Long>()

    fun add(id: Long) {
        if (reached.add(id)) pending.add(id)
    }
    seeds.forEach(::add)
    while (pending.isNotEmpty()) {
        if (reached.size > most) return null
        val id = pending.removeFirst()
        together[id].orEmpty().forEach { group -> group.forEach(::add) }
        for (position in positions[id].orEmpty()) relations.of(position, ::add)
    }
    return reached
}

/** What matching asks of all the records at once: what statements cover, and of which accounts there are statements. */
private class Whole(
    records: List<Record>,
) {
    private val halves = records.filter { it.speaks }.flatMap { it.halves() }
    val coverage: Map<CoverageKey, Coverage> = coverage(halves)
    val statements: Set<StatementKey> = halves.mapTo(mutableSetOf()) { it.own.movement.statementKey() }
}

/** A record as matching sees it: in halves if money passed through, and then as a whole too, as answers see it. */
private fun Record.matchedParts(): List<Record> = if (passesThrough) halves() + this else listOf(this)

/** Records on a day that a source's statements of an account now cover, or no longer do. */
private fun seedsOfCoverage(
    was: Whole,
    now: Whole,
    records: List<Record>,
): Set<Long> {
    val changed =
        (was.coverage.keys + now.coverage.keys)
            .map { was.coverage[it] to now.coverage[it] }
            .filter { [old, new] -> old != new }
            .distinct()
    if (changed.isEmpty()) return emptySet()
    return records
        .filter { record -> changed.any { [old, new] -> (old?.contains(record.date) == true) != (new?.contains(record.date) == true) } }
        .mapTo(mutableSetOf()) { it.id }
}

/** Records that name an account which there now is a statement of in an asset, or no longer is. */
private fun seedsOfStatements(
    was: Whole,
    now: Whole,
    records: List<Record>,
): Set<Long> {
    val changed = (was.statements - now.statements) + (now.statements - was.statements)
    if (changed.isEmpty()) return emptySet()
    val accounts = changed.mapTo(mutableSetOf()) { it.accountId to it.account }
    return records
        .filter { record ->
            record.lines.any {
                val key = it.movement.statementKey()
                (key.accountId to key.account) in accounts
            }
        }.mapTo(mutableSetOf()) { it.id }
}

/** An asset and the size of an amount of it, whatever the sign. */
private data class AmountKey(
    val asset: AccountKeyPart,
    val size: String,
)

/** Every amount that a step of matching other than the one that adds up could find [record] by, or look for. */
private fun amountKeys(record: Record): List<AmountKey> {
    val movements =
        if (record.speaks) {
            val trade = if (record.trade) record.tradeDebits().flatMap { it.variants } else emptyList()
            record.own.variants + record.claim.variants + record.claim.landingVariants + trade
        } else {
            record.lines.flatMap { it.variants + it.landingVariants }
        }
    return movements
        .flatMap { movement -> movement.assetKeys().map { AmountKey(it, movement.amount.sizeKey()) } }
        .distinct()
}

private fun accountsOf(
    role: LineRole,
    movement: Movement,
): List<LineKey> = movement.accountKeys().map { LineKey(role, it) }

private const val EXCHANGE_BUCKET_SECONDS = 10L

/**
 * Everything that a step of matching asks of two records, each to be looked up from either of them. A step may ask more, as
 * whether both are still unmatched: leaving that out only reaches further.
 */
private class Relations(
    private val nodes: List<Record>,
    private val was: Whole,
    private val now: Whole,
) {
    private val identified = mutableMapOf<TransactionIdentifier, MutableList<Long>>()
    private val decidedBy = mutableMapOf<Long, MutableList<Long>>()
    private val copies = mutableMapOf<CopyKey, MutableList<Long>>()
    private val halves = mutableMapOf<Pair<String, Long>, MutableList<Record>>()
    private val speaking = nodes.indices.filter { nodes[it].speaks }
    private val amounts = Neighbours(nodes, ::amountKeys)
    private val parts =
        Neighbours(speaking.map(nodes::get)) { record ->
            ownKeys(record.own.movement, record.strategy) +
                record.claim.landings.flatMap { claimedKeys(it, record.strategy) }
        }
    private val targets =
        Neighbours(speaking.map(nodes::get)) { record ->
            ownKeys(record.own.movement, record.strategy) + claimedKeys(record.own.movement, record.strategy)
        }
    private val named =
        Neighbours(speaking.map(nodes::get)) { record ->
            accountsOf(LineRole.OWN, record.own.movement) + accountsOf(LineRole.CLAIMED, record.claim.landing)
        }
    private val strategies = nodes.mapTo(mutableSetOf<String?>(null)) { it.strategy }

    /** Of each record that others could add up to, by its place among [speaking], those that could be its parts. */
    private val partsOfTargets = mutableMapOf<Int, Set<Record>>()

    init {
        for (node in nodes) {
            node.identifiers.forEach { identified.getOrPut(it) { mutableListOf() }.add(node.id) }
            node.decided.sameEvent.keys
                .forEach { decidedBy.getOrPut(it) { mutableListOf() }.add(node.id) }
            if (node.speaks) {
                copies.getOrPut(copyKey(node)) { mutableListOf() }.add(node.id)
                val institution = node.institution
                val instant = node.instant
                if (institution != null && instant != null && node.exchangeHalf) {
                    val bucket = instant.epochSeconds.floorDiv(EXCHANGE_BUCKET_SECONDS)
                    halves.getOrPut(institution.lowercase() to bucket) { mutableListOf() }.add(node)
                }
            }
        }
    }

    private fun copyKey(record: Record) = CopyKey(record.date, nameKey(record.description), record.lines.map { it.movement })

    fun of(
        position: Int,
        add: (Long) -> Unit,
    ) {
        val node = nodes[position]
        node.identifiers.forEach { identified.remove(it)?.forEach(add) }
        node.decided.sameEvent.keys
            .forEach(add)
        decidedBy[node.id].orEmpty().forEach(add)
        for (other in amounts.of(node, amountKeys(node)).map(nodes::get)) {
            if (other.id != node.id && pairs(node, other)) add(other.id)
        }
        if (!node.speaks) return
        copies.remove(copyKey(node))?.forEach(add)
        sums(position, add)
        names(node, add)
        exchange(node, add)
    }

    /** Whether steps 2 to 4 or 6 could pair them, or one is an answer that claims what the other says. */
    private fun pairs(
        first: Record,
        second: Record,
    ): Boolean {
        if (first.source == second.source || !recordsFitWindow(first, second)) return false
        if (!first.speaks) return claimedBy(first, second)
        if (!second.speaks) return claimedBy(second, first)
        return listOf(was, now).any {
            matchStep(first, second, it.coverage) != null || matchStep(second, first, it.coverage) != null
        } ||
            aloneFits(first, second) { side -> side.claimIsOpen(was.statements) || side.claimIsOpen(now.statements) }
    }

    /** Step 5: from a record to what it could be part of, and from that to its parts. */
    private fun sums(
        position: Int,
        add: (Long) -> Unit,
    ) {
        val node = nodes[position]
        val own = node.own.movement
        // The index of targets is by each one's own strategy, so every other strategy is asked for.
        val wanted =
            others(node).flatMap { strategy ->
                ownKeys(own, strategy) + node.claim.landings.flatMap { claimedKeys(it, strategy) }
            }
        for (place in targets.of(node, wanted)) {
            if (node in partsOf(place)) add(nodes[speaking[place]].id)
        }
        partsOf(speaking.binarySearch(position)).forEach { add(it.id) }
    }

    /** The strategies whose records can add up with this one's: not its own. */
    private fun others(record: Record): List<String?> = strategies.filter { it == null || it != record.strategy }

    private fun partsOf(place: Int): Set<Record> =
        partsOfTargets.getOrPut(place) {
            val target = nodes[speaking[place]]
            val movement = target.own.movement
            val keys = others(target).flatMap { ownKeys(movement, it) + claimedKeys(movement, it) }
            parts
                .of(target, keys)
                .map { nodes[speaking[it]] }
                .filter { it.source != target.source && it.id != target.id && recordsFitWindow(it, target) }
                .groupBy { it.source }
                .values
                .flatMapTo(mutableSetOf()) { possibleParts(target, it) }
        }

    /** Records that name each other but don't add up, which are asked about. */
    private fun names(
        node: Record,
        add: (Long) -> Unit,
    ) {
        if (node.trade) return
        val lookup = accountsOf(LineRole.OWN, node.claim.landing) + accountsOf(LineRole.CLAIMED, node.own.movement)
        for (other in named.of(node, lookup).map { nodes[speaking[it]] }) {
            if (other.source == node.source || other.trade || !recordsFitWindow(node, other)) continue
            if (asked(node, other) || asked(other, node)) add(other.id)
        }
    }

    private fun asked(
        namer: Record,
        named: Record,
    ): Boolean = names(namer, named) && differenceBetween(namer, named) != null

    private fun exchange(
        node: Record,
        add: (Long) -> Unit,
    ) {
        val institution = node.institution?.lowercase() ?: return
        val bucket = node.instant?.epochSeconds?.floorDiv(EXCHANGE_BUCKET_SECONDS) ?: return
        if (!node.exchangeHalf) return
        for (near in bucket - 1..bucket + 1) {
            halves[institution to near].orEmpty().filter { halvesFit(node, it) }.forEach { add(it.id) }
        }
    }
}
