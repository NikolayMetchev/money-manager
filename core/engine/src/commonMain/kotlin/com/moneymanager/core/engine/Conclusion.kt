package com.moneymanager.core.engine

/** For overlapping readings, use the most recently produced own line for each account. */
internal fun conclude(records: List<Record>): Conclusion {
    val ordered = records.sortedWith(compareBy(Record::producedAt, { it.source.value }, Record::id))
    val own =
        ordered
            .groupBy { Triple(it.own.movement.accountId, it.own.movement.account, it.own.movement.assetId to it.own.movement.asset) }
            .values
    val legs =
        if (own.size == 1) {
            ordered.last().lines.map { it.movement }
        } else {
            own.map { it.last().own.movement }
        }
    return Conclusion(records, legs)
}
