package com.moneymanager.importer

import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.observationmatcher.AccountKeyPart
import com.moneymanager.observationmatcher.Bounds
import com.moneymanager.observationmatcher.CopyKey
import com.moneymanager.observationmatcher.LineKey
import com.moneymanager.observationmatcher.LineRole
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Neighbours
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.accountKeys
import com.moneymanager.observationmatcher.aloneFits
import com.moneymanager.observationmatcher.assetKeys
import com.moneymanager.observationmatcher.claimIsOpen
import com.moneymanager.observationmatcher.claimYieldsTo
import com.moneymanager.observationmatcher.claimedBy
import com.moneymanager.observationmatcher.claimedKeys
import com.moneymanager.observationmatcher.differenceBetween
import com.moneymanager.observationmatcher.halvesFit
import com.moneymanager.observationmatcher.matchStep
import com.moneymanager.observationmatcher.nameKey
import com.moneymanager.observationmatcher.names
import com.moneymanager.observationmatcher.ownKeys
import com.moneymanager.observationmatcher.payerHasNoStatement
import com.moneymanager.observationmatcher.possibleParts
import com.moneymanager.observationmatcher.recordsFitWindow
import com.moneymanager.observationmatcher.sizeKey
import com.moneymanager.observationmatcher.tradeDebits
import kotlin.concurrent.Volatile

/** A record as matching sees it: in halves if money passed through, and then as a whole too, as answers see it. */
private fun Record.matchedParts(): List<Record> = if (passesThrough) halves() + this else listOf(this)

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

private fun exchangeBucket(record: Record): Long? = record.instant?.epochSeconds?.floorDiv(EXCHANGE_BUCKET_SECONDS)

private fun copyKey(record: Record) = CopyKey(record.date, nameKey(record.description), record.lines.map { it.movement })

/**
 * Records, looked up by everything that a step of matching asks of two of them. It depends on nothing but the records it is
 * of, so what is built for one change serves the next, for the records that are still the very same ones.
 */
internal class RecordIndex(
    records: List<Record>,
) {
    private val byId = records.associateBy { it.id }
    private val parts = records.map { it to it.matchedParts() }

    /** Each record as matching sees it, and the record that each of those is a view of. */
    val nodes: List<Record> = parts.flatMap { it.second }
    val owners: List<Record> = parts.flatMap { [record, views] -> views.map { record } }

    val positions: Map<Long, List<Int>> = nodes.indices.groupBy { nodes[it].id }
    val bounds = Bounds(nodes)

    val identified = mutableMapOf<TransactionIdentifier, MutableList<Int>>()
    val decidedBy = mutableMapOf<Long, MutableList<Int>>()
    val copies = mutableMapOf<CopyKey, MutableList<Int>>()
    val exchanges = mutableMapOf<Pair<String, Long>, MutableList<Int>>()

    /** The positions of those that speak, which the three indexes below count by. */
    val speaking: List<Int> = nodes.indices.filter { nodes[it].speaks }
    val amounts = Neighbours(nodes, ::amountKeys)
    val addingParts =
        Neighbours(speaking.map(nodes::get)) { record ->
            ownKeys(record.own.movement, record.strategy) +
                record.claim.landings.flatMap { claimedKeys(it, record.strategy) }
        }
    val targets =
        Neighbours(speaking.map(nodes::get)) { record ->
            ownKeys(record.own.movement, record.strategy) + claimedKeys(record.own.movement, record.strategy)
        }
    val named =
        Neighbours(speaking.map(nodes::get)) { record ->
            accountsOf(LineRole.OWN, record.own.movement) + accountsOf(LineRole.CLAIMED, record.claim.landing)
        }

    init {
        nodes.forEachIndexed { position, node ->
            node.identifiers.forEach { identified.getOrPut(it) { mutableListOf() }.add(position) }
            node.decided.sameEvent.keys
                .forEach { decidedBy.getOrPut(it) { mutableListOf() }.add(position) }
            if (node.speaks) {
                copies.getOrPut(copyKey(node)) { mutableListOf() }.add(position)
                val institution = node.institution
                val bucket = exchangeBucket(node)
                if (institution != null && bucket != null && node.exchangeHalf) {
                    exchanges.getOrPut(institution.lowercase() to bucket) { mutableListOf() }.add(position)
                }
            }
        }
    }

    /** The record of this id that it was built from. */
    fun record(id: Long): Record? = byId[id]
}

/** Lets go of what was kept of the records, once the database is closed: it is some hundreds of megabytes of a large one. */
fun forgetKeptRecords() = KeptRecords.forget()

/**
 * What was read of the records the last time a change was about to start, and their index. The next one reads again only
 * what differs, if the database says that nothing that sources said has been written since, whoever wrote. Only the last
 * database is kept, and it is let go before memory runs out ([Droppable]).
 */
internal class KeptRecords private constructor(
    val loaded: LoadedRecords,
    private val built: Lazy<RecordIndex>,
) {
    val index: RecordIndex get() = built.value

    companion object {
        @Volatile
        private var held: Droppable<KeptRecords>? = null

        /** Null if nothing is kept, or it was let go for lack of memory. */
        val last: KeptRecords? get() = held?.get()

        /** An index that is out of date for more than one record in this many is built again. */
        private const val MOST_OUT_OF_DATE = 10

        /** Keeps [loaded], with the index of [before] where it still serves. */
        fun keep(
            before: KeptRecords?,
            loaded: LoadedRecords,
        ): KeptRecords {
            val old =
                before
                    ?.takeIf { it.loaded.source.mark == loaded.source.mark && it.built.isInitialized() }
                    ?.built
                    ?.takeIf { index ->
                        loaded.records.count { index.value.record(it.id) !== it } <= loaded.records.size / MOST_OUT_OF_DATE
                    }
            val records = loaded.records
            return KeptRecords(loaded, old ?: lazy { RecordIndex(records) }).also { held = Droppable(it) }
        }

        fun forget() {
            held = null
        }
    }
}

/**
 * Everything that a step of matching asks of two records, each to be looked up from either of them. A step may ask more, as
 * whether both are still unmatched: leaving that out only reaches further.
 *
 * The records are those of after the change, and the [changed] ones as they were before too. They are looked up in [kept]
 * where they are the very same there, and in an index of the rest.
 */
internal class Relations(
    records: List<Record>,
    changed: List<Record>,
    private val was: Whole,
    private val now: Whole,
    kept: RecordIndex?,
) {
    private val current = records.associateBy { it.id }
    private val before = changed.associateBy { it.id }
    private val layers: List<RecordIndex> =
        if (kept == null) {
            listOf(RecordIndex(records + changed))
        } else {
            listOf(kept, RecordIndex((records + changed).filter { kept.record(it.id) !== it }))
        }
    private val bounds = layers.map { it.bounds }.reduce(Bounds::plus)
    private val strategies = (records + changed).mapTo(mutableSetOf<String?>(null)) { it.strategy }

    // What one of them was looked up by leads to all that share it, so it needn't be looked up again.
    private val identifiersSeen = mutableSetOf<TransactionIdentifier>()
    private val copiesSeen = mutableSetOf<CopyKey>()

    /** Of each record that others could add up to, those that could be its parts. */
    private val partsOfTargets = mutableMapOf<Pair<Int, Int>, Set<Record>>()

    /** Of each layer, which of its positions hold one of the records of this change. Asked of every candidate, so kept. */
    private val valid: Map<RecordIndex, BooleanArray> =
        layers.associateWith { index ->
            BooleanArray(index.owners.size) { position ->
                val owner = index.owners[position]
                current[owner.id] === owner || before[owner.id] === owner
            }
        }

    private fun RecordIndex.holds(position: Int): Boolean = valid.getValue(this)[position]

    private fun RecordIndex.held(found: List<Int>?): List<Record> {
        val holding = valid.getValue(this)
        return found.orEmpty().filter { holding[it] }.map(nodes::get)
    }

    /** Of the positions among those that speak. */
    private fun RecordIndex.heldSpeaking(found: List<Int>): List<Int> {
        val holding = valid.getValue(this)
        return found.filter { holding[speaking[it]] }
    }

    /** Adds every record that any step could pair with the record [id]. */
    fun of(
        id: Long,
        add: (Long) -> Unit,
    ) {
        layers.forEachIndexed { layer, index ->
            for (position in index.positions[id].orEmpty()) {
                if (index.holds(position)) of(layer, position, add)
            }
        }
    }

    private fun of(
        layer: Int,
        position: Int,
        add: (Long) -> Unit,
    ) {
        val node = layers[layer].nodes[position]

        fun addAll(records: List<Record>) = records.forEach { add(it.id) }
        for (identifier in node.identifiers) {
            if (identifiersSeen.add(identifier)) layers.forEach { addAll(it.held(it.identified[identifier])) }
        }
        node.decided.sameEvent.keys
            .forEach(add)
        layers.forEach { addAll(it.held(it.decidedBy[node.id])) }
        val amounts = amountKeys(node)
        for (index in layers) {
            for (other in index.held(index.amounts.of(node, amounts, bounds))) {
                if (other.id != node.id && pairs(node, other)) add(other.id)
            }
        }
        if (!node.speaks) return
        val copy = copyKey(node)
        if (copiesSeen.add(copy)) layers.forEach { addAll(it.held(it.copies[copy])) }
        sums(layer, position, add)
        names(node, add)
        exchange(node, add)
    }

    /** Whether steps 2 to 4 or 6 could pair them, or one is an answer that claims what the other says. */
    private fun pairs(
        first: Record,
        second: Record,
    ): Boolean {
        if (first.source == second.source || !recordsFitWindow(first, second)) return false
        val unstated = { side: Record -> side.payerHasNoStatement(was.statements) || side.payerHasNoStatement(now.statements) }
        if (!first.speaks) return claimedBy(first, second, unstated)
        if (!second.speaks) return claimedBy(second, first, unstated)
        return listOf(was, now).any {
            matchStep(first, second, it.coverage) != null || matchStep(second, first, it.coverage) != null
        } ||
            aloneFits(first, second) { side, other ->
                listOf(was, now).any { side.claimIsOpen(it.statements) || side.claimYieldsTo(other, it.statements) }
            }
    }

    /** Step 5: from a record to what it could be part of, and from that to its parts. */
    private fun sums(
        layer: Int,
        position: Int,
        add: (Long) -> Unit,
    ) {
        val node = layers[layer].nodes[position]
        val own = node.own.movement
        // The index of targets is by each one's own strategy, so every other strategy is asked for.
        val wanted =
            others(node).flatMap { strategy ->
                ownKeys(own, strategy) + node.claim.landings.flatMap { claimedKeys(it, strategy) }
            }
        layers.forEachIndexed { targetLayer, index ->
            for (place in index.heldSpeaking(index.targets.of(node, wanted, bounds))) {
                if (node in partsOf(targetLayer, place)) add(index.nodes[index.speaking[place]].id)
            }
        }
        partsOf(layer, layers[layer].speaking.binarySearch(position)).forEach { add(it.id) }
    }

    /** The strategies whose records can add up with this one's: not its own. */
    private fun others(record: Record): List<String?> = strategies.filter { it == null || it != record.strategy }

    private fun partsOf(
        layer: Int,
        place: Int,
    ): Set<Record> =
        partsOfTargets.getOrPut(layer to place) {
            val target = layers[layer].let { it.nodes[it.speaking[place]] }
            val movement = target.own.movement
            val keys = others(target).flatMap { ownKeys(movement, it) + claimedKeys(movement, it) }
            layers
                .flatMap { index ->
                    index.heldSpeaking(index.addingParts.of(target, keys, bounds)).map { index.nodes[index.speaking[it]] }
                }.filter { it.source != target.source && it.id != target.id && recordsFitWindow(it, target) }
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
        for (index in layers) {
            for (place in index.heldSpeaking(index.named.of(node, lookup, bounds))) {
                val other = index.nodes[index.speaking[place]]
                if (other.source == node.source || other.trade || !recordsFitWindow(node, other)) continue
                if (asked(node, other) || asked(other, node)) add(other.id)
            }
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
        val bucket = exchangeBucket(node) ?: return
        if (!node.exchangeHalf) return
        for (near in bucket - 1..bucket + 1) {
            for (index in layers) {
                index.held(index.exchanges[institution to near]).filter { halvesFit(node, it) }.forEach { add(it.id) }
            }
        }
    }
}
