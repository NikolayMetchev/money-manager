package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.survivorOf
import com.moneymanager.observationmatcher.fromLedgerUnits
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One total that a document states, and what the same figure of the same subject adds up to over its period. */
data class TotalPoint(
    val line: Long,
    val record: Long,
    val from: Instant,
    val to: Instant,
    val stated: BigDecimal,
    val ours: BigDecimal,
    /** Its record moves no money: it states a whole year, as a P60 does, and agrees within a unit of its currency. */
    val document: Boolean,
    /** The missing payslip that explains why this one differs, if it is a new difference. */
    val missing: MissingPayslip? = null,
) {
    val difference: BigDecimal get() = stated - ours
}

data class TotalCheck(
    val subject: String,
    val figure: String,
    val asset: String,
    val points: List<TotalPoint>,
    /**
     * Where a difference first appears or changes, among totals of one period start. A difference that stays is one problem,
     * and one that goes away is none. One that a missing payslip explains isn't a problem of its own.
     */
    val problems: List<TotalPoint>,
    /** Documents that state one figure for one period, and disagree: a P60 and the year's last payslip. */
    val disagreements: List<List<TotalPoint>>,
    /** What was counted before the first payslip that we have, in a year that we don't have from its start. No mistake. */
    val before: List<TotalPoint>,
)

/**
 * Compares the totals stated for one figure of one subject with the figure's lines over each period (reconciliation.md,
 * "Checking totals"), one check for each asset, as two are never added up.
 */
suspend fun LedgerDatabase.checkTotals(
    subject: String,
    figure: String,
): List<TotalCheck> = totalChecks { it.subject == subject && it.figure == figure }

/** [checkTotals] of every job and figure, reading what they share once. */
suspend fun LedgerDatabase.checkAllTotals(): List<TotalCheck> = totalChecks { true }

private data class TotalKey(
    val subject: String,
    val figure: String,
    val asset: String,
)

private data class StatedTotal(
    val line: Long,
    val record: Long,
    val from: Instant,
    val to: Instant,
    val amount: BigDecimal,
    val document: Boolean,
) {
    val firstDay: LocalDate = from.toLocalDateTime(TimeZone.UTC).date
    val lastDay: LocalDate = to.toLocalDateTime(TimeZone.UTC).date

    /** A payslip's total of its own pay day. */
    val own: Boolean get() = !document && firstDay == lastDay
}

/** An amount that counts towards a figure, on the day that the records that say so give: a payslip's pay day. */
private data class FigureMovement(
    val day: LocalDate,
    val amount: BigDecimal,
    val records: Set<Long>,
)

private suspend fun LedgerDatabase.totalChecks(wanted: (TotalKey) -> Boolean): List<TotalCheck> {
    val amounts = decisionsInForce().amounts
    val merges = activeMerges()
    val symbols =
        read.queriesQueries
            .everyAsset()
            .awaitAsList()
            .associate { it.id to it.symbol }

    fun asset(
        id: Long?,
        text: String,
    ): String = id?.let { symbols[survivorOf(it, merges)] } ?: text

    val totals =
        read.reconciliationQueries
            .allStatedTotals()
            .awaitAsList()
            .map {
                TotalKey(it.subject, it.figure, asset(it.asset_id, it.asset)) to
                    StatedTotal(
                        it.record_line_id,
                        it.record_id,
                        Instant.fromEpochSeconds(it.from_timestamp),
                        Instant.fromEpochSeconds(it.to_timestamp),
                        amounts[it.record_line_id]?.value ?: BigDecimal(it.amount),
                        !it.moves,
                    )
            }.filter { wanted(it.first) }
            .groupBy({ it.first }, { it.second })
    if (totals.isEmpty()) return emptyList()
    val withLines =
        read.reconciliationQueries
            .figuresWithLines()
            .awaitAsList()
            .map { it.subject to it.figure }
            .toSet()
    val movements = figureMovements(::asset)
    val missing = missingPayslips().groupBy { it.subject }
    val periods = payslipPeriods().groupBy { it.subject }
    return totals.entries
        .sortedWith(compareBy({ it.key.subject }, { it.key.figure }, { it.key.asset }))
        .map { [key, stated] ->
            val ordered = stated.sortedWith(compareBy({ it.from }, { it.to }, { it.line }))
            val points =
                ordered.map { total ->
                    val ours =
                        if (key.subject to key.figure in withLines) {
                            lineSum(total, movements[key].orEmpty())
                        } else {
                            statedSum(total, ordered)
                        }
                    TotalPoint(total.line, total.record, total.from, total.to, total.amount, ours, total.document)
                }
            compared(key, points, missing[key.subject].orEmpty(), periods[key.subject].orEmpty())
        }
}

/** Lines count on their record's day. A payslip's own total is of its own lines, so that two of one day stay apart. */
private fun lineSum(
    total: StatedTotal,
    movements: List<FigureMovement>,
): BigDecimal {
    val within = movements.filter { it.day >= total.firstDay && it.day <= total.lastDay }
    val own = if (total.own) within.filter { total.record in it.records } else emptyList()
    return own.ifEmpty { within }.fold(BigDecimal.ZERO) { sum, movement -> sum + movement.amount }
}

/**
 * For a figure that no line has: what the payslips' own totals add up to over the period. A payslip that only prints the
 * total so far adds what was added since the one before it, so only a total that falls differs.
 */
private fun statedSum(
    total: StatedTotal,
    totals: List<StatedTotal>,
): BigDecimal {
    val within = totals.filter { it.firstDay >= total.firstDay && it.lastDay <= total.lastDay }
    if (total.own) return total.amount
    // Documents alone are compared with each other: the shortest periods within tile a longer one.
    if (within.all { it.document }) return shortest(within).fold(BigDecimal.ZERO) { all, part -> all + part.amount }
    val soFar =
        within
            .filter { !it.document && it.firstDay == total.firstDay && it.lastDay <= total.lastDay }
            .sortedBy { it.lastDay }
            .distinctBy { it.record }
    val own = within.filter { it.own }.distinctBy { it.record }
    var sum = BigDecimal.ZERO
    var previous: StatedTotal? = null
    for (cumulative in soFar) {
        val added =
            own.filter { it.lastDay <= cumulative.lastDay && previous?.let { before -> it.lastDay > before.lastDay } != false }
        sum +=
            if (added.isNotEmpty()) {
                added.fold(BigDecimal.ZERO) { all, part -> all + part.amount }
            } else {
                val before = previous?.amount ?: BigDecimal.ZERO
                if (cumulative.amount.abs() < before.abs()) BigDecimal.ZERO else cumulative.amount - before
            }
        previous = cumulative
    }
    val later = own.filter { previous?.let { last -> it.lastDay > last.lastDay } != false }
    return when {
        previous == null && later.isEmpty() -> total.amount
        total.document -> sum + later.fold(BigDecimal.ZERO) { all, part -> all + part.amount }
        else -> sum
    }
}

/** Those of [totals] that hold no shorter one, one for each period. */
private fun shortest(totals: List<StatedTotal>): List<StatedTotal> {
    val periods = totals.distinctBy { it.from to it.to }
    return periods.filter { candidate ->
        periods.none { other -> other !== candidate && other.from >= candidate.from && other.to <= candidate.to }
    }
}

// A payslip's rounding can differ from its totals by a penny, and a document for a whole year by a unit of its currency.
private val PENNY = BigDecimal("0.01")
private val UNIT = BigDecimal("1")

private fun BigDecimal.beyond(tolerance: BigDecimal): Boolean = abs() > tolerance

private fun TotalPoint.differsAnew(previous: BigDecimal): Boolean {
    val tolerance = if (document) UNIT else PENNY
    return difference.beyond(tolerance) && (difference - previous).beyond(tolerance)
}

private class Differences {
    val before = mutableListOf<TotalPoint>()
    val problems = mutableListOf<TotalPoint>()
    val explained = mutableMapOf<Long, MissingPayslip>()
}

/** Where the difference first appears or changes among the totals of one period start, given in the order of their ends. */
private fun newDifferences(
    series: List<TotalPoint>,
    missing: List<MissingPayslip>,
    payslips: List<PayslipPeriod>,
): Differences {
    val found = Differences()
    val start =
        series
            .first()
            .from
            .toLocalDateTime(TimeZone.UTC)
            .date
    val halfWay = payslips.filter { it.yearStart == start }.minOfOrNull { it.firstDate }?.let { it > start } == true
    // Documents of one period are each compared with the period before, not with each other.
    var previous = BigDecimal.ZERO
    var previousDay: LocalDate? = null
    series.groupBy { it.to }.entries.sortedBy { it.key }.forEach { [to, same] ->
        val day = to.toLocalDateTime(TimeZone.UTC).date
        for (point in same.filter { it.differsAnew(previous) }) {
            if (halfWay && previousDay == null && !point.document) {
                found.before += point
                continue
            }
            val since = previousDay.takeUnless { point.document }
            val hole = missing.firstOrNull { it.paidBetween(start, since, day) }
            if (hole == null) found.problems += point else found.explained[point.line] = hole
        }
        previous = same.last().difference
        previousDay = day
    }
    return found
}

/** Paid from [start] to [day], and after [since] if that is given. */
private fun MissingPayslip.paidBetween(
    start: LocalDate,
    since: LocalDate?,
    day: LocalDate,
): Boolean = payDay in start..day && since?.let { payDay > it } != false

private fun compared(
    key: TotalKey,
    points: List<TotalPoint>,
    missing: List<MissingPayslip>,
    payslips: List<PayslipPeriod>,
): TotalCheck {
    val differences = points.groupBy { it.from }.values.map { newDifferences(it, missing, payslips) }
    val explained = differences.flatMap { it.explained.entries }.associate { it.key to it.value }
    val marked = points.map { point -> explained[point.line]?.let { point.copy(missing = it) } ?: point }
    val before = differences.flatMap { it.before }
    val problems = differences.flatMap { it.problems }
    val disagreements =
        marked
            .groupBy { it.from to it.to }
            .values
            .filter { same ->
                val tolerance = if (same.any { it.document }) UNIT else PENNY
                (same.maxOf { it.stated } - same.minOf { it.stated }).beyond(tolerance)
            }
    return TotalCheck(key.subject, key.figure, key.asset, marked, problems, disagreements, before)
}

/**
 * Each figure's amounts, on the day of the record that says so: its legs, and the parts of the lines that support a leg,
 * once per leg.
 */
private suspend fun LedgerDatabase.figureMovements(asset: (Long?, String) -> String): Map<TotalKey, List<FigureMovement>> {
    val decided = decisionsInForce().records

    fun day(
        record: Long,
        written: String,
    ): LocalDate = LocalDate.parse(decided[record]?.time?.value?.date ?: written)

    val movements = mutableMapOf<TotalKey, MutableList<FigureMovement>>()
    read.reconciliationQueries
        .allFigureLegs()
        .awaitAsList()
        .groupBy { TotalKey(it.subject, it.figure, asset(it.asset_id, it.asset)) to it.leg_id }
        .forEach { [group, rows] ->
            val first = rows.minBy { it.line_id }
            movements.getOrPut(group.first) { mutableListOf() } +=
                FigureMovement(day(first.record_id, first.event_date), BigDecimal(first.amount), rows.map { it.record_id }.toSet())
        }
    read.reconciliationQueries
        .allFigureSubLines()
        .awaitAsList()
        .groupBy { TotalKey(it.subject, it.figure, asset(it.asset_id, it.asset)) to it.leg_id }
        .forEach { [group, rows] ->
            val line = rows.minOf { it.line_id }
            val records = rows.map { it.record_id }.toSet()
            for (row in rows.filter { it.line_id == line }) {
                movements.getOrPut(group.first) { mutableListOf() } +=
                    FigureMovement(day(row.record_id, row.event_date), fromLedgerUnits(row.amount), records)
            }
        }
    return movements
}
