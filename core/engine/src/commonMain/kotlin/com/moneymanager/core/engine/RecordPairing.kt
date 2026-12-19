package com.moneymanager.core.engine

import com.moneymanager.core.model.Standing

/** Pairs each record at most once, starting with the strongest surviving evidence. */
internal fun pairRecords(
    stored: List<Record>,
    incoming: List<Record>,
    coordinatesValid: Boolean,
    recordsWithDecisions: Set<Long>,
): Map<Int, Long> {
    val old = stored.toMutableList()
    val fresh = incoming.indices.toMutableList()
    val pairs = mutableMapOf<Int, Long>()

    fun pair(
        index: Int,
        record: Record,
    ) {
        pairs[index] = record.id
        old.remove(record)
        fresh.remove(index)
    }

    fun uniqueMatches(matches: (Record, Record) -> Boolean) {
        val candidates =
            fresh.associateWith { index -> old.filter { matches(it, incoming[index]) && compatibleIdentifiers(it, incoming[index]) } }
        val counts =
            candidates.values
                .flatten()
                .groupingBy { it.id }
                .eachCount()
        for ([index, records] in candidates) {
            val record = records.singleOrNull() ?: continue
            if (counts[record.id] == 1) pair(index, record)
        }
    }

    if (coordinatesValid) {
        // A row inserted above a decided record takes its place: the decision must not move to what is now in that row.
        uniqueMatches { previous, next ->
            val places = previous.originRows()
            places.isNotEmpty() && places == next.originRows() &&
                (previous.id !in recordsWithDecisions || sameDateAndMovements(previous, next))
        }
    }
    uniqueMatches { previous, next -> previous.identifiers.intersect(next.identifiers).isNotEmpty() }
    for (index in fresh.toList()) {
        val next = incoming[index]
        val candidates = old.filter { sameDateAndMovements(it, next) && compatibleIdentifiers(it, next) }
        val candidate = candidates.firstOrNull() ?: continue
        val tied = candidates.size > 1 || fresh.count { sameDateAndMovements(candidate, incoming[it]) } > 1
        if (!tied || candidates.none { it.id in recordsWithDecisions }) pair(index, candidate)
    }
    return pairs
}

private fun Record.originRows() =
    lines
        .filter { it.standing == Standing.Own }
        .ifEmpty { lines }
        .ifEmpty { stated }
        .flatMap { it.rows }
        .toSet()

private fun compatibleIdentifiers(
    previous: Record,
    next: Record,
): Boolean {
    val old = previous.identifiers.groupBy { it.type }
    val new = next.identifiers.groupBy { it.type }
    return old.keys.intersect(new.keys).all { type -> old.getValue(type).intersect(new.getValue(type).toSet()).isNotEmpty() }
}

private fun sameDateAndMovements(
    previous: Record,
    next: Record,
): Boolean {
    if (previous.date != next.date) return false
    val old =
        previous.lines
            .filter { it.standing == Standing.Own }
            .ifEmpty { previous.lines }
            .ifEmpty { previous.stated }
            .map { it.movement }
    val new =
        next.lines
            .filter { it.standing == Standing.Own }
            .ifEmpty { next.lines }
            .ifEmpty { next.stated }
            .map { it.movement }
    return old.groupingBy { it.copy(accountId = null, assetId = null) }.eachCount() ==
        new.groupingBy { it.copy(accountId = null, assetId = null) }.eachCount()
}
