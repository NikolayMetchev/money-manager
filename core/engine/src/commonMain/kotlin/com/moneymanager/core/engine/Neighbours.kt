package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.datetime.LocalDate

/**
 * The records that could pair with one, found by key and date instead of by trying every pair. A lookup gives the positions
 * of every record that shares a key and could fit the matching window, in order: the caller still checks each one exactly,
 * so the answer is the one trying every pair would give.
 */
internal class Neighbours(
    records: List<Record>,
    keys: (Record) -> Collection<Any>,
) {
    private val limit = records.maxOfOrNull { it.window ?: DEFAULT_WINDOW } ?: DEFAULT_WINDOW

    /** Counting every record's holidays as closed leaves the fewest business days, so it reaches furthest. */
    private val closed = records.flatMapTo(mutableSetOf()) { record -> record.holidays.map { it.toEpochDays() } }
    private val weekends = records.fold(0) { bits, record -> bits or record.weekend }

    /** How far a day reaches, which every lookup asks and is several steps to work out. */
    private val reaches = mutableMapOf<Long, Long>()
    private val index: Map<Any, DayIndex>

    init {
        val entries = mutableMapOf<Any, MutableList<Pair<Long, Int>>>()
        records.forEachIndexed { position, record ->
            val days = record.epochDays()
            for (key in keys(record).toSet()) {
                val list = entries.getOrPut(key) { mutableListOf() }
                days.forEach { list += it to position }
            }
        }
        index = entries.mapValues { [_, list] -> DayIndex(list.sortedWith(compareBy({ it.first }, { it.second }))) }
    }

    fun of(
        record: Record,
        lookup: Collection<Any>,
    ): List<Int> {
        val days = record.epochDays()
        val from = reaches.getOrPut(days.min() * 2) { reach(days.min(), -1) }
        val to = reaches.getOrPut(days.max() * 2 + 1) { reach(days.max(), 1) }
        // A list sorted once is several times cheaper than a set, for the many positions a busy account has.
        val found = mutableListOf<Int>()
        for (key in lookup.toSet()) index[key]?.between(from, to, found)
        found.sort()
        return found.filterIndexed { at, position -> at == 0 || found[at - 1] != position }
    }

    /**
     * The furthest day that is at most [limit] business days from [day]. Like [businessDaysApart], it counts the days after the
     * earlier of the two up to the later: going forward the day stepped onto, going back the day stepped off.
     */
    private fun reach(
        day: Long,
        direction: Int,
    ): Long {
        // Places that between them rest every day: no two of them do, so a pair still has an open day each week.
        if (weekends == EVERY_DAY) return day + direction * (DAYS_A_WEEK * (limit + 1) + closed.size)
        var count = 0
        var current = day
        while (true) {
            val next = current + direction
            if (!closedOn(if (direction > 0) next else current)) count++
            if (count > limit) return current
            current = next
        }
    }

    private fun closedOn(day: Long): Boolean = day in closed || rests(day, weekends)

    private class DayIndex(
        entries: List<Pair<Long, Int>>,
    ) {
        private val days = LongArray(entries.size) { entries[it].first }
        private val positions = IntArray(entries.size) { entries[it].second }

        fun between(
            from: Long,
            to: Long,
            into: MutableList<Int>,
        ) {
            var low = 0
            var high = days.size
            while (low < high) {
                val middle = (low + high) / 2
                if (days[middle] < from) low = middle + 1 else high = middle
            }
            var at = low
            while (at < days.size && days[at] <= to) into += positions[at++]
        }
    }
}

private fun Record.epochDays(): List<Long> =
    timeRange?.let {
        (LocalDate.parse(it.start).toEpochDays()..LocalDate.parse(it.endInclusive).toEpochDays()).toList()
    } ?: days.map { it.toEpochDays() }

/** What a line says, to be found by another that says the same: see [Neighbours]. */
internal data class LineKey(
    val role: LineRole,
    val account: AccountKeyPart,
    /** The asset and which way the money went, if the lookup asks for those too. */
    val asset: AccountKeyPart? = null,
    val received: Boolean? = null,
    /** The strategy that read the record, if the lookup asks for that. */
    val strategy: String? = null,
)

internal enum class LineRole { OWN, CLAIMED }

/** The keys a movement's account is found by: two movements are about one account only if they share one. */
internal fun Movement.accountKeys(): List<AccountKeyPart> =
    listOfNotNull(accountId?.let { AccountKeyPart.Id(it) }, AccountKeyPart.Name(account))

/** As [accountKeys], of the asset. */
internal fun Movement.assetKeys(): List<AccountKeyPart> = listOfNotNull(assetId?.let { AccountKeyPart.Id(it) }, AccountKeyPart.Name(asset))

internal sealed interface AccountKeyPart {
    data class Id(
        val id: Long,
    ) : AccountKeyPart

    data class Name(
        val name: String,
    ) : AccountKeyPart
}

/** The size of an amount, whatever its sign and however many zeros it was written with. */
internal fun BigDecimal.sizeKey(): String {
    val text = abs().plain()
    return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
}
