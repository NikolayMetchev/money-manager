package com.moneymanager.pages.sources

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.BalanceCheck
import com.moneymanager.core.queries.CoveredAccount
import com.moneymanager.core.queries.CoveringSource
import com.moneymanager.core.queries.SourceCoverage
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.pages.frame.leftOutByPerson
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure
import com.moneymanager.pages.parts.matchesQuery
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** What a row of what is covered is for. */
enum class CoverageMode(
    val title: String,
) {
    ACCOUNT("By account"),
    STRATEGY("By strategy"),
}

/** What is covered as the database has it, before a person narrows it. */
data class CoverageData(
    val coverage: SourceCoverage,
    val checks: List<BalanceCheck>,
    val decimals: Map<String, Int>,
)

/** A hole that is worth saying. */
data class CoverageHole(
    val gap: CoverageGap,
    val says: String,
)

data class CoverageRow(
    val key: String,
    val name: String,
    val spans: List<CoveredSpan>,
    val stretches: List<CoveredStretch>,
    val gaps: List<CoverageGap>,
    /** Said under the bar: what is missing. */
    val holes: List<CoverageHole> = emptyList(),
    /** Such as `to 30 June`. */
    val until: String = "",
    /** A line for each kind of source, under an account. */
    val kinds: List<CoverageRow> = emptyList(),
    /** The connection that can be downloaded for what is missing. Without one, a file is asked for. */
    val download: String? = null,
)

data class CoverageView(
    /** The first and last day of the bars. */
    val from: LocalDate,
    val to: LocalDate,
    val ticks: List<AxisTick>,
    val rows: List<CoverageRow>,
    /** The years that can be looked at one at a time. */
    val years: List<Int>,
    /** What the filter by person left out. */
    val leftOut: List<String>,
)

private const val TYPED = "Typed by you"
private const val NO_STRATEGY = "Unknown strategy"

private fun CoveringSource.kindName(): String = if (kind == SourceKind.TYPED) TYPED else strategy ?: NO_STRATEGY

/**
 * The days of each source. Downloads of one connection follow on from each other: each asks from where the one before
 * it got to, so one that found nothing new covers those days too.
 */
private fun daysOfSources(sources: List<CoveringSource>): Map<Long, Pair<LocalDate, LocalDate>> {
    val days = mutableMapOf<Long, Pair<LocalDate, LocalDate>>()
    for (source in sources.filter { it.kind != SourceKind.DOWNLOAD }) {
        val first = source.first ?: continue
        days[source.id] = first to (source.last ?: first)
    }
    for (connection in sources.filter { it.kind == SourceKind.DOWNLOAD }.groupBy { it.name }.values) {
        var reached: LocalDate? = null
        for (source in connection.sortedWith(compareBy({ it.reaches ?: it.last }, { it.id }))) {
            val to = listOfNotNull(source.last, source.reaches).maxOrNull() ?: continue
            val from = minOf(listOfNotNull(source.first, reached?.next).minOrNull() ?: to, to)
            days[source.id] = from to to
            reached = to
        }
    }
    return days
}

/** The days that the sources of [account] cover it, with the downloads of its connections that found nothing for it. */
private fun spansOf(
    account: CoveredAccount,
    sources: Map<Long, CoveringSource>,
): List<CoveredSpan> {
    val statements = account.statements.associateBy { it.source }
    val own = statements.keys.mapNotNull(sources::get)
    val connections = own.filter { it.kind == SourceKind.DOWNLOAD }.map { it.name }.toSet()
    val files =
        own.filter { it.kind != SourceKind.DOWNLOAD }.map {
            val days = statements.getValue(it.id)
            CoveredSpan(it.id, it.name, days.first, days.last)
        }
    val downloads =
        connections.flatMap { connection ->
            var reached: LocalDate? = null
            sources.values
                .filter { it.kind == SourceKind.DOWNLOAD && it.name == connection }
                .sortedWith(compareBy({ it.reaches ?: it.last }, { it.id }))
                .mapNotNull { source ->
                    val days = statements[source.id]
                    // Nothing is covered before the first download that lists this account.
                    if (days == null && reached == null) return@mapNotNull null
                    val to = listOfNotNull(days?.last, source.reaches).maxOrNull() ?: return@mapNotNull null
                    val from = minOf(listOfNotNull(days?.first, reached?.next).minOrNull() ?: to, to)
                    reached = to
                    CoveredSpan(source.id, source.name, from, to)
                }
        }
    return (files + downloads).sortedWith(compareBy({ it.from }, { it.source }))
}

private fun row(
    key: String,
    name: String,
    spans: List<CoveredSpan>,
    today: LocalDate,
): CoverageRow {
    val stretches = coveredStretches(spans)
    val last = stretches.lastOrNull()?.to
    return CoverageRow(
        key,
        name,
        spans,
        stretches,
        coverageGaps(stretches, today),
        until = last?.let { "to ${dateText(it, withYear = it.year != today.year)}" }.orEmpty(),
    )
}

/**
 * What a balance says of the days between `gap`: the money that went in or out without a source, no money, or nothing
 * as no statement states a balance on both sides.
 */
private sealed interface Balances {
    data class Moved(
        val change: BigDecimal,
        val asset: String,
    ) : Balances

    data object Agree : Balances

    data object Silent : Balances
}

private fun balancesAcross(
    checks: List<BalanceCheck>,
    gap: CoverageGap,
): Balances {
    var agree = false
    for (check in checks) {
        val points = check.points.map { it to it.time.toLocalDateTime(TimeZone.UTC).date }
        val before = points.lastOrNull { it.second < gap.from }?.first
        val after = points.firstOrNull { it.second > gap.to }?.first
        if (before == null || after == null) continue
        val change = after.difference - before.difference
        if (change.compareTo(BigDecimal.ZERO) != 0) return Balances.Moved(change, check.asset)
        agree = true
    }
    return if (agree) Balances.Agree else Balances.Silent
}

private fun holdsAMonth(gap: CoverageGap): Boolean {
    val first = LocalDate(gap.from.year, gap.from.month, 1)
    val start = if (first == gap.from) first else first.plus(DatePeriod(months = 1))
    return start.plus(DatePeriod(months = 1)).previous <= gap.to
}

private fun monthName(month: Month): String = month.name.lowercase().replaceFirstChar { it.uppercase() }

/** Such as `March 2026`, `March to May 2026` or `3 April to 12 May 2026`. */
fun periodText(gap: CoverageGap): String {
    val [from, to] = gap
    if (from.day != 1 || to.next.day != 1) return coveredDays(from.toString(), to.toString()).orEmpty()
    val last = "${monthName(to.month)} ${to.year}"
    return when {
        from.year == to.year && from.month == to.month -> last
        from.year == to.year -> "${monthName(from.month)} to $last"
        else -> "${monthName(from.month)} ${from.year} to $last"
    }
}

/**
 * The holes of an account worth saying. A hole is missing only if something is: where the balances on both sides
 * agree, it is a gap in the bar and no more. Where no statement gives a balance, only a whole month is said.
 */
private fun holesOf(
    row: CoverageRow,
    checks: List<BalanceCheck>,
    decimals: Map<String, Int>,
    today: LocalDate,
): List<CoverageHole> =
    row.gaps.mapNotNull { gap ->
        when (val balances = balancesAcross(checks, gap)) {
            Balances.Agree -> {
                null
            }

            is Balances.Moved -> {
                val amount = figure(balances.change.abs(), balances.asset, decimals[balances.asset] ?: 0, Signs.NONE)
                val way = if (balances.change < BigDecimal.ZERO) "went out" else "came in"
                CoverageHole(gap, "${periodText(gap)} is missing. The balance says that $amount $way")
            }

            Balances.Silent -> {
                if (!holdsAMonth(gap)) {
                    null
                } else if (gap.to == today) {
                    CoverageHole(gap, "Nothing since ${dateText(gap.from.previous, withYear = gap.from.year != today.year)}")
                } else {
                    CoverageHole(gap, "Nothing for ${periodText(gap)}")
                }
            }
        }
    }

private fun accountRow(
    account: CoveredAccount,
    sources: Map<Long, CoveringSource>,
    data: CoverageData,
    today: LocalDate,
): CoverageRow {
    val spans = spansOf(account, sources)
    val whole = row("account:${account.id}", account.name, spans, today)
    val kinds =
        spans
            .groupBy { sources.getValue(it.source).kindName() }
            .entries
            .sortedBy { it.key.lowercase() }
            .map { [kind, those] -> row("account:${account.id}:$kind", kind, those, today) }
    val connected = spans.filter { sources.getValue(it.source).kind == SourceKind.DOWNLOAD }
    return whole.copy(
        holes = holesOf(whole, data.checks.filter { it.accountId == account.id }, data.decimals, today),
        until = whole.until.ifEmpty { "No statement or download yet" },
        kinds = kinds,
        download = connected.maxByOrNull { it.to }?.let { sources.getValue(it.source).strategy },
    )
}

private fun strategyRows(
    sources: Map<Long, CoveringSource>,
    wanted: Set<Long>?,
    today: LocalDate,
): List<CoverageRow> =
    daysOfSources(sources.values.toList())
        .filterKeys { wanted == null || it in wanted }
        .entries
        .map { [id, days] -> sources.getValue(id).kindName() to CoveredSpan(id, sources.getValue(id).name, days.first, days.second) }
        .groupBy({ it.first }, { it.second })
        .entries
        .sortedWith(compareBy({ it.key == TYPED }, { it.key.lowercase() }))
        .map { [kind, spans] -> row("strategy:$kind", kind, spans.sortedWith(compareBy({ it.from }, { it.source })), today) }

/**
 * What is covered, narrowed by [query] to accounts of that name, by [people] to their accounts, and to [year] if one is
 * chosen. The bars start at the first source shown and end today.
 */
fun coverageView(
    data: CoverageData,
    today: LocalDate,
    mode: CoverageMode = CoverageMode.ACCOUNT,
    query: String = "",
    people: Set<Long> = emptySet(),
    year: Int? = null,
): CoverageView {
    val sources = data.coverage.sources.associateBy { it.id }
    val accounts =
        data.coverage.accounts
            .filter { matchesQuery(query, it.name) }
    val [theirs, others] = accounts.partition { people.isEmpty() || it.owners.any(people::contains) }
    val leftOut = leftOutByPerson(others.count { it.owners.isEmpty() }, others.count { it.owners.isNotEmpty() })
    val rows =
        when (mode) {
            CoverageMode.ACCOUNT -> {
                theirs.map { accountRow(it, sources, data, today) }
            }

            CoverageMode.STRATEGY -> {
                val narrowed = query.isNotBlank() || people.isNotEmpty()
                val wanted = theirs.flatMap { account -> account.statements.map { it.source } }.toSet().takeIf { narrowed }
                strategyRows(sources, wanted, today)
            }
        }
    val starts = rows.mapNotNull { it.stretches.firstOrNull()?.from }
    val first = starts.minOrNull() ?: today.minus(DatePeriod(years = 1))
    val from = year?.let { LocalDate(it, Month.JANUARY, 1) } ?: first
    val to = year?.let { minOf(LocalDate(it, Month.DECEMBER, 31), today) } ?: maxOf(today, rows.maxEnd() ?: today)
    return CoverageView(
        from,
        to,
        axisTicks(from, to),
        rows,
        (first.year..today.year).toList(),
        if (mode == CoverageMode.ACCOUNT || people.isNotEmpty()) leftOut else emptyList(),
    )
}

private fun List<CoverageRow>.maxEnd(): LocalDate? = mapNotNull { it.stretches.lastOrNull()?.to }.maxOrNull()

/** The sources of a row that cover [day], or all of them without one: the newest first. */
fun CoverageRow.covering(day: LocalDate?): List<CoveredSpan> =
    spans
        .filter { day == null || day in it.from..it.to }
        .sortedWith(compareByDescending<CoveredSpan> { it.to }.thenByDescending { it.source })

/** The hole that [day] is in, if it is one that is said. */
fun CoverageRow.holeAt(day: LocalDate): CoverageHole? = holes.firstOrNull { day in it.gap.from..it.gap.to }

/**
 * The stretches from [from] to [to] that no source covers for the account [account]. Nothing for one that no source is a
 * statement of, as there is nothing to say of it.
 */
fun uncoveredDays(
    coverage: SourceCoverage,
    account: Long,
    from: LocalDate,
    to: LocalDate,
): List<CoverageGap> {
    val covered = coverage.accounts.firstOrNull { it.id == account } ?: return emptyList()
    val spans = spansOf(covered, coverage.sources.associateBy { it.id })
    if (spans.isEmpty()) return emptyList()
    val gaps = mutableListOf<CoverageGap>()
    var day = from
    for (stretch in coveredStretches(spans)) {
        if (stretch.to < day || stretch.from > to) continue
        if (stretch.from > day) gaps += CoverageGap(day, stretch.from.previous)
        day = stretch.to.next
    }
    if (day <= to) gaps += CoverageGap(day, to)
    return gaps
}
