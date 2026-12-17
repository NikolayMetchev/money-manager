package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal

/** A residual amount is evidence only when both records have exactly one compatible candidate. */
internal fun residualPairs(records: List<Record>): List<List<Record>> {
    val byAmount = records.groupBy { it.own.movement.asset to it.own.movement.amount }
    val candidates =
        records.associateWith { record ->
            byAmount[record.own.movement.asset to -record.own.movement.amount].orEmpty().filter { oppositeAmounts(record, it) }
        }
    val used = mutableSetOf<Record>()
    return records.mapNotNull { record ->
        val other = candidates.getValue(record).singleOrNull() ?: return@mapNotNull null
        if (candidates.getValue(other).singleOrNull() != record || !used.add(record)) return@mapNotNull null
        used.add(other)
        listOf(record, other)
    }
}

internal fun oppositeAmounts(
    first: Record,
    second: Record,
): Boolean {
    if (first.source == second.source || !recordsFitWindow(first, second)) return false
    val own = first.own.movement
    val other = second.own.movement
    if (own.account == other.account || own.asset != other.asset ||
        (own.amount + other.amount).compareTo(BigDecimal.ZERO) != 0
    ) {
        return false
    }
    val claim = first.claim.movement.account
    val otherClaim = second.claim.movement.account
    return (claim == UNIDENTIFIED || otherClaim == UNIDENTIFIED) &&
        (claim == UNIDENTIFIED || claim == other.account) &&
        (otherClaim == UNIDENTIFIED || otherClaim == own.account)
}
