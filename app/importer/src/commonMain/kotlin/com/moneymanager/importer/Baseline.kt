package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.importengineapi.MatchSuggestion
import com.moneymanager.observationmatcher.Coverage
import com.moneymanager.observationmatcher.CoverageKey
import com.moneymanager.observationmatcher.MATCHING_ORDER
import com.moneymanager.observationmatcher.Matched
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.StatementKey
import com.moneymanager.observationmatcher.Suggestion
import com.moneymanager.observationmatcher.coverage
import com.moneymanager.observationmatcher.matchAll
import com.moneymanager.observationmatcher.statementKey

// Matching only what a change can reach (import-engine/README.md, "Matching everything, or only what changed"). The answer is
// that of matching everything, as long as whatever a step of matching asks about two records is one of the relations here.

/** How the records were matched before a change: what they were, which were one event, and what was asked about them. */
internal class Baseline(
    val records: List<Record>,
    val groups: List<List<Long>>,
    val suggestions: List<MatchSuggestion>,
    /** What [records] were read from, to read again only what changed. */
    val loaded: LoadedRecords? = null,
    /** What is kept of [records] from one request to the next. */
    val kept: KeptRecords? = null,
)

/** What is stored of the last matching, or null if nothing there can be relied on, as after a location changed. */
internal suspend fun LedgerDatabase.baseline(): Baseline? {
    if (read.suggestionsQueries.suggestionsAreOutdated().awaitAsOne()) return null
    val transactions =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .groupBy({ it.transaction_id }, { it.record_id })
    val aside =
        read.ledgerQueries
            .setAsideRecords()
            .awaitAsList()
            .filter { it.reason in WORKED_OUT_SET_ASIDE }
            .groupBy({ it.event_record_id }, { it.record_id })
    val last = KeptRecords.last
    val loaded = loadRecords(last?.loaded)
    val kept = KeptRecords.keep(last, loaded)
    return Baseline(loaded.records, transactions.values + aside.values, suggestions().matches, loaded, kept)
}

/** The baseline that the next change of one request starts from, once [matched] is what [records] were matched as. */
internal fun baselineOf(
    records: List<Record>,
    matched: Matched,
    loaded: LoadedRecords? = null,
): Baseline =
    Baseline(
        records,
        matched.groups.map { group -> group.map { it.id } },
        matched.suggestions.map { suggestion ->
            MatchSuggestion(suggestion.kind, suggestion.records.map { it.id }, suggestion.difference)
        },
        loaded,
    )

/**
 * What matching everything would give, matching again only what a change from [before] can reach and keeping the rest. Null
 * if it reaches so much that matching everything is as quick, or if the baseline doesn't cover what is left.
 */
internal fun matchReached(
    before: Baseline,
    records: List<Record>,
    /** The most records worth matching apart. */
    most: Int = records.size / 2,
    index: RecordIndex? = before.kept?.index,
    onPhase: (String) -> Unit = {},
    checkCancellation: () -> Unit = {},
): Matched? {
    onPhase("Finding records affected by changes")
    val reached = reach(before, records, most, index)
    if (NarrowWork.comparedWithWhole) {
        check(reached == reach(before, records, most, index = null)) { "What is kept reaches something else" }
    }
    if (reached == null) return null
    onPhase("Collecting existing matches")
    val byId = records.associateBy { it.id }
    val kept =
        before.groups
            .filter { group -> group.none { it in reached } }
            .map { group -> group.map { byId[it] ?: return null }.sortedWith(MATCHING_ORDER) }
    val matched = matchAll(records.filter { it.id in reached }, records, onPhase, checkCancellation)
    onPhase("Combining new and existing matches")
    val suggestions =
        before.suggestions
            .filter { suggestion -> suggestion.records.none { it in reached } }
            .map { suggestion ->
                Suggestion(suggestion.kind, suggestion.records.map { byId[it] ?: return null }, suggestion.difference)
            }
    return Matched(matched.groups + kept, matched.suggestions + suggestions)
}

/**
 * The records that a change can reach: those that are new, gone or read differently, those that what matching asks of all
 * records at once now answers differently, those that no stored event holds, and then every record that any step could pair
 * with one of these, or that was one event or one question with one, until nothing is added. Records that are
 * gone are among them, so that nothing is kept of them. Null once there are more than [most].
 */
internal fun reach(
    before: Baseline,
    records: List<Record>,
    most: Int,
    /** The records as they were looked up before, so that only what differs from them is looked up anew. */
    index: RecordIndex? = before.kept?.index,
): Set<Long>? {
    val old = before.records.associateBy { it.id }
    val new = records.associateBy { it.id }
    val together = mutableMapOf<Long, MutableList<List<Long>>>()
    for (group in before.groups + before.suggestions.map { it.records }) {
        group.forEach { together.getOrPut(it) { mutableListOf() }.add(group) }
    }
    val grouped = before.groups.flatMapTo(mutableSetOf()) { it }
    val changed = (old.keys + new.keys).filter { old[it] != new[it] }
    val seeds = changed.toMutableSet()
    new.keys.filterTo(seeds) { it !in grouped }
    val was = Whole(before.records)
    val now = Whole(records)
    seeds += seedsOfCoverage(was, now, records)
    seeds += seedsOfStatements(was, now, records)
    if (seeds.size > most) return null
    // A changed record is looked from as it was too, so that what it could be paired with no longer is reached.
    val relations = Relations(records, changed.mapNotNull(old::get), was, now, index)
    val reached = mutableSetOf<Long>()
    val pending = ArrayDeque<Long>()

    fun add(id: Long) {
        if (reached.add(id)) pending.add(id)
    }
    seeds.forEach(::add)
    while (pending.isNotEmpty()) {
        if (reached.size > most) return null
        val id = pending.removeFirst()
        together[id].orEmpty().forEach { group -> group.forEach(::add) }
        relations.of(id, ::add)
    }
    return reached
}

/** What matching asks of all the records at once: what statements cover, and of which accounts there are statements. */
internal class Whole(
    records: List<Record>,
) {
    private val halves = records.filter { it.speaks }.flatMap { it.halves() }
    val coverage: Map<CoverageKey, Coverage> = coverage(halves)
    val statements: Set<StatementKey> = halves.mapTo(mutableSetOf()) { it.own.movement.statementKey() }
}

/** Records on a day that a source's statements of an account now cover, or no longer do. */
private fun seedsOfCoverage(
    was: Whole,
    now: Whole,
    records: List<Record>,
): Set<Long> {
    val changed =
        (was.coverage.keys + now.coverage.keys)
            .map { was.coverage[it] to now.coverage[it] }
            .filter { [old, new] -> old != new }
            .distinct()
    if (changed.isEmpty()) return emptySet()
    return records
        .filter { record -> changed.any { [old, new] -> (old?.contains(record.date) == true) != (new?.contains(record.date) == true) } }
        .mapTo(mutableSetOf()) { it.id }
}

/** Records that name an account which there now is a statement of in an asset, or no longer is. */
private fun seedsOfStatements(
    was: Whole,
    now: Whole,
    records: List<Record>,
): Set<Long> {
    val changed = (was.statements - now.statements) + (now.statements - was.statements)
    if (changed.isEmpty()) return emptySet()
    val accounts = changed.mapTo(mutableSetOf()) { it.accountId to it.account }
    return records
        .filter { record ->
            record.lines.any {
                val key = it.movement.statementKey()
                (key.accountId to key.account) in accounts
            }
        }.mapTo(mutableSetOf()) { it.id }
}
