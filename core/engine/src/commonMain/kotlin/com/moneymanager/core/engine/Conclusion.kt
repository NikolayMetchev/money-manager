package com.moneymanager.core.engine

/** For overlapping readings, use the most recently produced own line for each account. */
internal fun conclude(records: List<Record>): Conclusion {
    val ordered = records.sortedWith(compareBy(Record::producedAt, { it.source.value }, Record::id))
    val own = ordered.groupBy { it.own.movement.accountId to it.own.movement.account }.values
    val legs =
        if (own.size == 1) {
            ordered.last().lines.map { it.movement }
        } else {
            own.map { it.last().own.movement }
        }
    return Conclusion(records, legs)
}
