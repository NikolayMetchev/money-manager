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
    return first.dates.any { a ->
        second.dates.any { b ->
            businessDaysApart(LocalDate.parse(a), LocalDate.parse(b), limit, first.holidays + second.holidays) <= limit
        }
    }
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

    fun joinUnlessRefused(
        firstMember: Int,
        secondMember: Int,
    ) {
        val first = memberGroup[firstMember]
        val second = memberGroup[secondMember]
        if (first != second && !refusedBetween(groups.getValue(first).map(ordered::get), groups.getValue(second).map(ordered::get))) {
            join(minOf(first, second), maxOf(first, second))
        }
    }
    for (index in ordered.indices) {
        for (other in index + 1..ordered.lastIndex) {
            if (sameEvent(ordered[index], ordered[other]) == true) joinUnlessRefused(index, other)
        }
    }
    val byIdentifier =
        ordered.indices.flatMap { index -> ordered[index].identifiers.map { it to index } }.groupBy({ it.first }, { it.second })
    for (identified in byIdentifier.values) {
        for (index in identified.drop(1)) joinUnlessRefused(identified.first(), index)
    }
    val byOwn = ordered.indices.flatMap { index -> ordered[index].own.variants.map { it to index } }.groupBy({ it.first }, { it.second })
    val byClaim =
        ordered.indices.flatMap { index -> ordered[index].claim.landingVariants.map { it to index } }.groupBy({ it.first }, { it.second })
    val coverage = coverage(ordered)
    for (step in 2..4) {
        val possible =
            ordered.indices.flatMap { index ->
                val record = ordered[index]
                val pool =
                    when (step) {
                        2 -> {
                            record.own.variants.flatMap { byOwn[it].orEmpty() }
                        }

                        3 -> {
                            record.claim.landingVariants.flatMap { byOwn[it].orEmpty() }
                        }

                        else -> {
                            record.claim.landingVariants.flatMap { byOwn[it].orEmpty() } +
                                record.own.variants.flatMap { byClaim[it].orEmpty() }
                        }
                    }
                pool
                    .distinct()
                    .filter {
                        it > index && matchStep(record, ordered[it], coverage) == step
                    }.map { other ->
                        // A pair that fits by what a person said is preferred to one that fits only by what the source said.
                        val decided = matchStep(record, ordered[other], coverage, Line::decidedVariants) == step
                        CandidatePair(index, other, timeDistance(record, ordered[other]) * 2 + if (decided) 0 else 1)
                    }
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
    val [kept, refused] = later.groups.partition { !refusedBetween(it, it) }
    return Matched(
        existing.filter { it.size > 1 } + kept + (later.left + refused.flatten()).map(::listOf),
        later.suggestions,
    )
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

/** A person said that some record of one group is not the same event as some record of the other. */
private fun refusedBetween(
    first: List<Record>,
    second: List<Record>,
): Boolean = first.any { a -> second.any { b -> a != b && sameEvent(a, b) == false } }

private fun groupsFit(
    first: List<Record>,
    second: List<Record>,
    coverage: Map<CoverageKey, Coverage>,
): Boolean =
    !refusedBetween(first, second) &&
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
    values: (Line) -> List<Movement> = Line::variants,
): Int? {
    if (first.source == second.source || !recordsFitWindow(first, second) || conflictingIdentifiers(first, second)) return null
    if (sameEvent(first, second) == false) return null
    if (first.trade || second.trade) return if (tradesAgree(first, second, values)) 2 else null
    val own = first.own.movement
    val otherOwn = second.own.movement
    val bothCoverDates =
        coverage[CoverageKey(first.source.value, own.accountKey())]?.contains(second.date) == true &&
            coverage[CoverageKey(second.source.value, otherOwn.accountKey())]?.contains(first.date) == true
    val sameDate = first.dates.any { it in second.dates }
    if (fits(values(first.own), values(second.own)) && (sameDate || bothCoverDates)) return 2
    val firstNamesSecond = fits(landings(first.claim, values), values(second.own))
    val secondNamesFirst = fits(landings(second.claim, values), values(first.own))
    if (firstNamesSecond && secondNamesFirst) return 3
    val firstCompletesSecond = firstNamesSecond && second.claim.movement.account == UNIDENTIFIED
    val secondCompletesFirst = secondNamesFirst && first.claim.movement.account == UNIDENTIFIED
    if (firstCompletesSecond || secondCompletesFirst) return 4
    return null
}

/** Two trades of one account, at about the same time, that gave and received the same. */
private fun tradesAgree(
    first: Record,
    second: Record,
    values: (Line) -> List<Movement>,
): Boolean =
    first.trade && second.trade && first.dates.any { it in second.dates } &&
        fits(values(first.own), values(second.own)) && fits(values(first.claim), values(second.claim))

private fun fits(
    first: List<Movement>,
    second: List<Movement>,
): Boolean = first.any { a -> second.any { b -> a.sameAmountAs(b) } }

private fun landings(
    claim: Line,
    values: (Line) -> List<Movement>,
): List<Movement> =
    values(claim).map { value -> claim.through.firstOrNull()?.let { value.copy(account = it.account, accountId = it.accountId) } ?: value }

internal const val UNIDENTIFIED = "Unidentified"

private fun Record.firstRow() = lines.flatMap { it.rows }.minWithOrNull(compareBy(SourceRow::sheet, SourceRow::row))
