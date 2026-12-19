package com.moneymanager.core.engine

import com.moneymanager.core.model.SourceRow
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.math.abs

private const val DEFAULT_WINDOW = 3
private const val MILLIS_PER_DAY = 86_400_000L

internal fun matchingWindow(
    first: Int?,
    second: Int?,
): Int = listOfNotNull(first, second).maxOrNull() ?: DEFAULT_WINDOW

internal fun businessDaysApart(
    first: LocalDate,
    second: LocalDate,
    limit: Int,
    holidays: Set<LocalDate> = emptySet(),
): Int {
    val from = minOf(first, second).toEpochDays()
    val to = maxOf(first, second).toEpochDays()
    var count = 0
    for (day in from + 1..to) {
        val date = LocalDate.fromEpochDays(day)
        if (date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) && date !in holidays) {
            count++
            if (count > limit) break
        }
    }
    return count
}

internal fun recordsFitWindow(
    first: Record,
    second: Record,
): Boolean {
    val limit = matchingWindow(first.window, second.window)
    return businessDaysApart(LocalDate.parse(first.date), LocalDate.parse(second.date), limit, first.holidays + second.holidays) <= limit
}

private data class AccountKey(
    val id: Long?,
    val name: String,
)

private fun Movement.accountKey(): AccountKey = AccountKey(accountId, if (accountId == null) account else "")

private data class CoverageKey(
    val source: String,
    val account: AccountKey,
)

private data class Coverage(
    val first: String,
    val last: String,
) {
    operator fun contains(date: String): Boolean = date in first..last
}

private fun coverage(records: List<Record>): Map<CoverageKey, Coverage> =
    records
        .groupBy {
            CoverageKey(it.source.value, it.own.movement.accountKey())
        }.mapValues { [_, values] -> Coverage(values.minOf { it.date }, values.maxOf { it.date }) }

internal fun match(records: List<Record>): List<List<Record>> = matchAll(records).groups

internal class Matched(
    val groups: List<List<Record>>,
    val suggestions: List<Suggestion>,
)

internal fun matchAll(records: List<Record>): Matched {
    val ordered =
        records.sortedWith(
            compareByDescending<Record> { it.producedAt }
                .thenBy { it.source.value }
                .thenBy { it.firstRow()?.sheet }
                .thenBy { it.firstRow()?.row }
                .thenBy { it.id },
        )
    val groups = ordered.indices.associateWith { listOf(it) }.toMutableMap()
    val memberGroup = ordered.indices.toMutableList()

    fun join(
        first: Int,
        second: Int,
    ) {
        val combined = groups.getValue(first) + groups.remove(second).orEmpty()
        groups[first] = combined.sorted()
        combined.forEach { memberGroup[it] = first }
    }
    val byIdentifier =
        ordered.indices.flatMap { index -> ordered[index].identifiers.map { it to index } }.groupBy({ it.first }, { it.second })
    for (identified in byIdentifier.values) {
        for (index in identified.drop(1)) {
            val first = memberGroup[identified.first()]
            val second = memberGroup[index]
            if (first != second) join(first, second)
        }
    }
    val byOwn = ordered.indices.groupBy { ordered[it].own.movement }
    val byClaim = ordered.indices.groupBy { ordered[it].claim.movement }
    val coverage = coverage(ordered)
    for (step in 2..4) {
        val possible =
            ordered.indices.flatMap { index ->
                val record = ordered[index]
                val pool =
                    when (step) {
                        2 -> byOwn[record.own.movement].orEmpty()
                        3 -> byOwn[record.claim.movement].orEmpty()
                        else -> byOwn[record.claim.movement].orEmpty() + byClaim[record.own.movement].orEmpty()
                    }
                pool
                    .filter {
                        it > index && matchStep(record, ordered[it], coverage) == step
                    }.map { CandidatePair(index, it, timeDistance(record, ordered[it])) }
            }
        while (true) {
            val candidates =
                possible
                    .mapNotNull { edge ->
                        val first = memberGroup[edge.first]
                        val second = memberGroup[edge.second]
                        if (first == second ||
                            !groupsFit(groups.getValue(first).map(ordered::get), groups.getValue(second).map(ordered::get), coverage)
                        ) {
                            null
                        } else {
                            CandidatePair(minOf(first, second), maxOf(first, second), edge.distance)
                        }
                    }.groupBy { it.first to it.second }
                    .values
                    .map { edges -> edges.minBy { it.distance } }
            val selected = selectPairs(candidates)
            if (selected.isEmpty()) break
            for (edge in selected) join(edge.first, edge.second)
        }
    }
    val existing = groups.values.map { indices -> indices.map(ordered::get) }
    val unmatched = existing.filter { it.size == 1 }.flatten()
    val later = laterSteps(ordered, unmatched)
    return Matched(existing.filter { it.size > 1 } + later.groups + later.left.map(::listOf), later.suggestions)
}

internal fun timeDistance(
    first: Record,
    second: Record,
): Long =
    if (first.instant != null && second.instant != null) {
        abs((first.instant - second.instant).inWholeMilliseconds)
    } else {
        abs(LocalDate.parse(first.date).toEpochDays() - LocalDate.parse(second.date).toEpochDays()) * MILLIS_PER_DAY
    }

private fun sameAccount(
    first: Movement,
    second: Movement,
): Boolean =
    if (first.accountId != null && second.accountId != null) first.accountId == second.accountId else first.account == second.account

private fun conflictingIdentifiers(
    first: Record,
    second: Record,
): Boolean {
    if (!sameAccount(first.own.movement, second.own.movement)) return false
    val old = first.identifiers.groupBy { it.type }
    val new = second.identifiers.groupBy { it.type }
    return old.keys.intersect(new.keys).any { old.getValue(it).intersect(new.getValue(it).toSet()).isEmpty() }
}

private fun groupsFit(
    first: List<Record>,
    second: List<Record>,
    coverage: Map<CoverageKey, Coverage>,
): Boolean =
    first.all { a ->
        second.all { b ->
            a.source != b.source && !conflictingIdentifiers(a, b) &&
                (!sameAccount(a.own.movement, b.own.movement) || matchStep(a, b, coverage) == 2)
        }
    }

private fun matchStep(
    first: Record,
    second: Record,
    coverage: Map<CoverageKey, Coverage>,
): Int? {
    if (first.source == second.source || !recordsFitWindow(first, second) || conflictingIdentifiers(first, second)) return null
    val own = first.own.movement
    val otherOwn = second.own.movement
    val bothCoverDates =
        coverage[CoverageKey(first.source.value, own.accountKey())]?.contains(second.date) == true &&
            coverage[CoverageKey(second.source.value, otherOwn.accountKey())]?.contains(first.date) == true
    if (own.sameAmountAs(otherOwn) && (first.date == second.date || bothCoverDates)) return 2
    val firstNamesSecond = first.claim.movement.sameAmountAs(otherOwn)
    val secondNamesFirst = second.claim.movement.sameAmountAs(own)
    if (firstNamesSecond && secondNamesFirst) return 3
    val firstCompletesSecond = firstNamesSecond && second.claim.movement.account == UNIDENTIFIED
    val secondCompletesFirst = secondNamesFirst && first.claim.movement.account == UNIDENTIFIED
    if (firstCompletesSecond || secondCompletesFirst) return 4
    return null
}

internal const val UNIDENTIFIED = "Unidentified"

private fun Record.firstRow() = lines.flatMap { it.rows }.minWithOrNull(compareBy(SourceRow::sheet, SourceRow::row))
