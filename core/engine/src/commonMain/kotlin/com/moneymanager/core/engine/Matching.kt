package com.moneymanager.core.engine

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
): Int {
    val from = minOf(first, second).toEpochDays()
    val to = maxOf(first, second).toEpochDays()
    var count = 0
    for (day in from + 1..to) {
        if (LocalDate.fromEpochDays(day).dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) {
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
    return businessDaysApart(LocalDate.parse(first.date), LocalDate.parse(second.date), limit) <= limit
}

internal fun match(records: List<Record>): List<List<Record>> {
    val unmatched = records.sortedWith(compareBy(Record::date, Record::instant, { it.source.value }, Record::id)).toMutableSet()
    val groups = mutableListOf<List<Record>>()
    val byOwn = unmatched.groupBy { it.own.movement }
    val byClaim = unmatched.groupBy { it.claim.movement }
    val byIdentifier = unmatched.flatMap { record -> record.identifiers.map { it to record } }.groupBy({ it.first }, { it.second })
    for (step in 1..4) {
        val available = unmatched.toList()
        for (record in available) {
            val pool =
                when (step) {
                    1 -> record.identifiers.flatMap { byIdentifier[it].orEmpty() }
                    2 -> byOwn[record.own.movement].orEmpty()
                    3 -> byOwn[record.claim.movement].orEmpty()
                    else -> byOwn[record.claim.movement].orEmpty() + byClaim[record.own.movement].orEmpty()
                }
            val partner =
                if (record in unmatched) {
                    pool
                        .filter { it != record && it in unmatched && matchStep(record, it) == step }
                        .minByOrNull { timeDistance(record, it) }
                } else {
                    null
                }
            if (partner == null) continue
            unmatched.remove(record)
            unmatched.remove(partner)
            groups.add(listOf(record, partner))
        }
    }
    val residual = residualPairs(unmatched.toList())
    val paired = residual.flatten().toSet()
    return groups + residual + (unmatched - paired).map(::listOf)
}

private fun timeDistance(
    first: Record,
    second: Record,
): Long =
    if (first.instant != null && second.instant != null) {
        abs((first.instant - second.instant).inWholeMilliseconds)
    } else {
        abs(LocalDate.parse(first.date).toEpochDays() - LocalDate.parse(second.date).toEpochDays()) * MILLIS_PER_DAY
    }

private fun matchStep(
    first: Record,
    second: Record,
): Int? {
    if (first.identifiers.any { it in second.identifiers }) return 1
    if (first.source == second.source || !recordsFitWindow(first, second)) return null
    val own = first.own.movement
    val otherOwn = second.own.movement
    if ((
            if (own.accountId != null &&
                otherOwn.accountId != null
            ) {
                own.accountId == otherOwn.accountId
            } else {
                own.account == otherOwn.account
            }
        ) &&
        first.identifiers.any { id -> second.identifiers.any { it.type == id.type } }
    ) {
        return null
    }
    if (first.date == second.date && own.sameAmountAs(otherOwn)) return 2
    val firstNamesSecond = first.claim.movement.sameAmountAs(otherOwn)
    val secondNamesFirst = second.claim.movement.sameAmountAs(own)
    if (firstNamesSecond && secondNamesFirst) return 3
    val firstCompletesSecond = firstNamesSecond && second.claim.movement.account == UNIDENTIFIED
    val secondCompletesFirst = secondNamesFirst && first.claim.movement.account == UNIDENTIFIED
    if (firstCompletesSecond || secondCompletesFirst) return 4
    return null
}

internal const val UNIDENTIFIED = "Unidentified"
