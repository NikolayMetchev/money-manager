package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LedgerReadKey
import com.moneymanager.database.sql.read.ledger.RecordsForMatching
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.observationmatcher.Decided
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Named
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.RecordDecisions
import com.moneymanager.observationmatcher.SATURDAY_SUNDAY
import com.moneymanager.observationmatcher.SubLine
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.Via
import com.moneymanager.observationmatcher.fromLedgerUnits
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

// Reading the records that matching works on. Most of what they are made of is what their sources said, which only a source
// changes, so a change that brings none reads it once and afterwards only what edits and decisions can change.

/** What was read and made of it, from which the next read of the same request starts. */
internal class LoadedRecords(
    val records: List<Record>,
    val source: SourceRows,
    val evidence: Evidence,
)

/** What only sources change. */
internal class SourceRows(
    /** Another one after any write of what sources said, which the database sees to itself. */
    val mark: String,
    /** The lines of each record, in the order that records are read. */
    val lines: Map<Long, List<RecordsForMatching>>,
    val identifiers: Map<Long, Set<TransactionIdentifier>>,
    val orders: Map<Long, OrderNumber>,
    val rows: Map<Long, Set<SourceRow>>,
    /** The records that matching leaves out, as something other than working them out set them aside. */
    val leftOut: Set<Long> = emptySet(),
)

/** What edits and decisions can change about records, besides the account and asset each line is read as. */
internal class Evidence(
    val decisions: DecisionsInForce,
    val exchanged: Set<Long>,
    val itemising: Set<Long>,
    val namingOwner: Set<Long>,
    /** Who owns each account that has an owner. */
    val owners: Map<Long, Set<Long>>,
    val institutions: Map<String, String>,
    val strategies: Map<String, String>,
    val through: Map<Long, List<Via>>,
    val subLines: Map<Long, List<SubLine>>,
    val ranges: Map<Long, List<Pair<String, String>>>,
    val calendars: MatchingCalendars,
    val places: CalendarPlaces,
    val voids: Map<Long, String>,
    val adoptions: Adoptions,
    val accountNames: Map<Long, String>,
    val assetSymbols: Map<Long, String>,
    val fees: Map<Long, Long>,
    val feeAccounts: Map<Long, FeeAccount>,
)

private val matchingReadKey = LedgerReadKey<LoadedRecords>()

internal suspend fun LedgerDatabase.recordsForMatching(): List<Record> =
    cachedReadWithPrevious(matchingReadKey) { before -> loadRecords(before) }.records

/**
 * The records among [ids] that matching works on, made as matching makes them, without reading the lines and file rows of all
 * the others.
 */
internal suspend fun LedgerDatabase.recordsForMatching(ids: Collection<Long>): List<Record> {
    val evidence = evidence()
    val source = sourceRows(mark = "", evidence.adoptions.records, only = ids)
    return source.lines.map { [id, lines] -> record(id, lines, source, evidence) }
}

/**
 * The records as they are now, and a record that is as it was [before] is the very same one. If [onlyChanged] and nothing
 * that sources said has been written since, only what has changed is read and made again; otherwise all of it is. Where all
 * that was written since is the records [written], as when one is typed, those are read and the others are kept.
 */
internal suspend fun LedgerDatabase.loadRecords(
    before: LoadedRecords? = null,
    onlyChanged: Boolean = true,
    written: Set<Long> = emptySet(),
): LoadedRecords {
    val evidence = evidence(before?.evidence)
    val mark = read.sourceMarkQueries.sourceMark().awaitAsOne()
    val leftOut =
        read.ledgerQueries
            .setAsideRecords()
            .awaitAsList()
            .filter { it.reason !in WORKED_OUT_SET_ASIDE }
            .mapTo(mutableSetOf()) { it.record_id }
    val kept =
        before?.takeIf {
            onlyChanged && it.evidence.adoptions.records == evidence.adoptions.records &&
                (it.source.mark == mark || (written.isNotEmpty() && it.source.leftOut - written == leftOut - written))
        }
    if (kept == null) {
        val source = sourceRows(mark, evidence.adoptions.records, leftOut = leftOut)
        val old = before?.records.orEmpty().associateBy { it.id }
        val records = source.lines.map { [id, lines] -> record(id, lines, source, evidence).keeping(old[id]) }
        return LoadedRecords(records, source, evidence)
    }
    val said =
        if (written.isEmpty()) {
            kept.source
        } else {
            kept.source
                .readingAgain(written, sourceRows(mark, evidence.adoptions.records, written, leftOut))
        }
    val lines = recognisedLines(said.lines, evidence)
    val dirty = evidence.changedSince(kept.evidence)
    val old = kept.records.associateBy { it.id }
    val source = SourceRows(mark, lines, said.identifiers, said.orders, said.rows, leftOut)
    val records =
        lines.map { [id, read] ->
            val previous = old[id]
            val same = dirty != null && read === kept.source.lines[id] && id !in dirty.records && read.none { it.line_id in dirty.lines }
            if (same && previous != null) previous else record(id, read, source, evidence).keeping(previous)
        }
    if (NarrowWork.comparedWithWhole) {
        val whole = loadRecords().records
        check(records == whole) { "Records read again differ: ${records.zip(whole).filter { it.first != it.second }.take(1)}" }
    }
    return LoadedRecords(records, source, evidence)
}

/** [previous] where it is equal to this one, so that what was looked up of it still holds. */
private fun Record.keeping(previous: Record?): Record = if (previous == this) previous else this

private suspend fun LedgerDatabase.sourceRows(
    mark: String,
    adopted: Set<Long>,
    only: Collection<Long>? = null,
    leftOut: Set<Long> = emptySet(),
): SourceRows {
    val first = if (only == null) 0L else Long.MAX_VALUE
    val records = only.orEmpty()
    return SourceRows(
        mark,
        read.ledgerQueries
            .recordsForMatching(WORKED_OUT_SET_ASIDE, adopted, first, records)
            .awaitAsList()
            .groupBy { it.id },
        read.matchingEvidenceQueries
            .allIdentifiers()
            .awaitAsList()
            // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
            .groupBy({ it.record_id }, { TransactionIdentifier(it.name, it.identifier_value) })
            .mapValues { it.value.toSet() },
        // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
        read.ordersQueries
            .recordOrders()
            .awaitAsList()
            .associate { it.record_id to OrderNumber(it.name, it.number) },
        read.ledgerQueries
            .matchingLineRows(first, records)
            .awaitAsList()
            .groupBy { it.line_id }
            // By hand until a Mappie release has Mr-Mappie/mappie#470 and #472: its mapper would not work on Wasm.
            .mapValues { [_, places] -> places.map { SourceRow(it.sheet.toInt(), it.row_number.toInt()) }.toSet() },
        leftOut,
    )
}

/**
 * These rows with those of [records] as [now] has them, in the order that reading all of them gives. [now] has only the lines
 * and file rows of [records], and all the identifiers and orders.
 */
private fun SourceRows.readingAgain(
    records: Set<Long>,
    now: SourceRows,
): SourceRows {
    val replaced = records.flatMapTo(mutableSetOf()) { id -> lines[id].orEmpty().map { it.line_id } }
    val merged =
        (lines.entries.filter { it.key !in records } + now.lines.entries)
            .sortedWith(compareBy({ it.value.first().checksum }, { it.key }))
            .associate { it.key to it.value }
    return SourceRows(now.mark, merged, now.identifiers, now.orders, rows - replaced + now.rows, now.leftOut)
}

private suspend fun LedgerDatabase.evidence(before: Evidence? = null): Evidence {
    val calendars = matchingCalendars(before?.places?.calendars.orEmpty())
    return Evidence(
        decisionsInForce(),
        read.ledgerQueries
            .exchangedLines()
            .awaitAsList()
            .toSet(),
        read.ledgerQueries
            .onlyItemisingRecords()
            .awaitAsList()
            .toSet(),
        read.ledgerQueries
            .linesNamingOwner()
            .awaitAsList()
            .toSet(),
        ownersAfterMerges(),
        read.ledgerQueries
            .sourceInstitutions()
            .awaitAsList()
            .associate { it.checksum to it.institution },
        read.ledgerQueries
            .sourceStrategies()
            .awaitAsList()
            .associate { it.checksum to it.strategy },
        read.entitiesQueries
            .allLineThrough()
            .awaitAsList()
            .groupBy({ it.record_line_id }, { Via(it.account_id, it.name) }),
        read.attributesQueries
            .allSubLines()
            .awaitAsList()
            .groupBy({ it.record_line_id }, { SubLine(it.description, fromLedgerUnits(it.amount)) }),
        read.attributesQueries
            .eventTimeRanges()
            .awaitAsList()
            .groupBy({ it.record_id }, { it.name to it.time_bound }),
        calendars,
        calendars.everywhere(),
        read.ledgerQueries
            .voidRecords()
            .awaitAsList()
            .associate { it.record_id to it.reason },
        adoptions(),
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .associate { it.id to it.name },
        read.ledgerQueries
            .matchingAssetSymbols()
            .awaitAsList()
            .associate { it.id to it.symbol },
        read.ledgerQueries
            .feeLines()
            .awaitAsList()
            .associate { it.record_line_id to it.charged_line_id },
        feeAccounts(),
    )
}

/**
 * Ownership is kept as sources said it, of the account and the person they were about then. Both may have been merged since,
 * and two accounts of one person have to be seen to share an owner.
 */
private suspend fun LedgerDatabase.ownersAfterMerges(): Map<Long, Set<Long>> {
    val merges = activeMerges()
    return read.entitiesQueries
        .allAccountOwners()
        .awaitAsList()
        .groupBy({ followEntityMerge(it.account_id, merges) }, { followEntityMerge(it.person_id, merges) })
        .mapValues { it.value.toSet() }
}

/** The lines with the account and the asset they are recognised as now. A record whose lines are as they were keeps them. */
private suspend fun LedgerDatabase.recognisedLines(
    lines: Map<Long, List<RecordsForMatching>>,
    evidence: Evidence,
): Map<Long, List<RecordsForMatching>> {
    val accounts =
        read.ledgerQueries
            .matchingLineAccounts()
            .awaitAsList()
            .associate { it.record_line_id to it.account_id }
    val assets =
        read.ledgerQueries
            .matchingLineAssets()
            .awaitAsList()
            .associate { it.record_line_id to it.asset_id }

    fun now(line: RecordsForMatching): RecordsForMatching {
        val accountId = accounts[line.line_id]
        val assetId = assets[line.line_id]
        val account = if (line.reported) accountId?.let(evidence.accountNames::get) ?: UNIDENTIFIED else line.written_account
        val asset = assetId?.let(evidence.assetSymbols::get) ?: line.written_asset
        val new = line.copy(account = account, account_id = accountId, asset = asset, asset_id = assetId)
        return if (new == line) line else new
    }
    return lines.mapValues { [_, read] ->
        val now = read.map(::now)
        if (now.indices.all { now[it] === read[it] }) read else now
    }
}

private suspend fun record(
    id: Long,
    lines: List<RecordsForMatching>,
    source: SourceRows,
    evidence: Evidence,
): Record {
    val decisions = evidence.decisions
    val adoptions = evidence.adoptions
    val first = lines.first()
    val own = lines.firstOrNull { it.standing == "OWN" }
    val ownAccount = own?.let { decisions.accounts[it.line_id]?.value ?: it.account_id }
    val calendar = evidence.calendars.of(ownAccount)
    val instant = first.instant?.let(Instant::parse)
    // A record is chosen as a whole, so its choice holds for every line.
    val chosen =
        lines.flatMap { decisions.chosen[it.line_id].orEmpty().entries }.groupBy({ it.key }, { it.value }).mapValues { [_, ids] ->
            ids.max()
        }
    return Record(
        SourceKey(first.checksum),
        if (instant != null && calendar != null) instant.toLocalDateTime(calendar.zone).date.toString() else first.event_date,
        first.description,
        lines
            .map {
                val adopted = it.line_id.takeIf { id in adoptions.records }?.let { line -> adoptions.accounts[line] }
                val account = if (id in adoptions.records) adopted?.let(evidence.accountNames::get) ?: UNIDENTIFIED else it.account
                val correctedAccount =
                    decisions.accounts[it.line_id]?.let { said ->
                        Decided(Named(said.value, evidence.accountNames.getValue(said.value)), said.word)
                    }
                val correctedAsset =
                    decisions.assets[it.line_id]?.let { said ->
                        Decided(Named(said.value, evidence.assetSymbols.getValue(said.value)), said.word)
                    }
                Line(
                    if (it.standing == "OWN") Standing.Own else Standing.Claimed,
                    Movement(
                        account,
                        it.asset,
                        BigDecimal(it.amount),
                        accountId = if (id in adoptions.records) adopted else it.account_id,
                        assetId = it.asset_id,
                    ),
                    rows = source.rows[it.line_id].orEmpty(),
                    id = it.line_id,
                    exchanged = it.line_id in evidence.exchanged,
                    decidedExchange = it.line_id in decisions.exchanged,
                    namesOwner = it.line_id in evidence.namingOwner && correctedAccount == null,
                    namesOwnAccount =
                        it.standing != "OWN" &&
                            evidence.shareOwner(ownAccount, correctedAccount?.value?.id ?: it.account_id),
                    subLines = evidence.subLines[it.line_id].orEmpty(),
                    through = evidence.through[it.line_id].orEmpty(),
                    correction = decisions.amounts[it.line_id],
                    accountCorrection = correctedAccount,
                    assetCorrection = correctedAsset,
                    chosen = chosen,
                )
            }.chargingFees(evidence.fees, evidence.feeAccounts),
        id = id,
        identifiers = source.identifiers[id].orEmpty(),
        window = first.business_days?.toInt(),
        instant = instant,
        attributes = evidence.ranges[id].orEmpty().toMap(),
        producedAt = Instant.parse(first.produced_at),
        voidReason = evidence.voids[id],
        onlyItemises = id in evidence.itemising,
        fillOf = source.orders[id],
        holidays = calendar?.holidays.orEmpty(),
        weekend = calendar?.weekend ?: SATURDAY_SUNDAY,
        institution = evidence.institutions[first.checksum],
        strategy = evidence.strategies[first.checksum],
        decided =
            decisions.records[id]
                ?: adoptions.carried[id].orEmpty().firstNotNullOfOrNull { decisions.records[it] }
                ?: RecordDecisions(),
    )
}

/** A fee goes to the fee account of the account its charged line is about, as that account is now. */
private fun List<Line>.chargingFees(
    fees: Map<Long, Long>,
    feeAccounts: Map<Long, FeeAccount>,
): List<Line> =
    map { line ->
        val charged = fees[line.id]?.let { id -> indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: return@map line
        val chargedTo = this[charged].decidedVariants.single()
        val fee = feeAccounts.feesOf(chargedTo)
        line.copy(
            movement = line.movement.copy(account = fee.name, accountId = fee.accountId),
            feeOf = charged,
        )
    }

/** The lines and records that what changed is about. */
private class Dirty(
    val lines: Set<Long>,
    val records: Set<Long>,
)

private fun <K> differing(
    old: Map<K, *>,
    new: Map<K, *>,
): Set<K> {
    val found = mutableSetOf<K>()
    for ([key, value] in new) if (old[key] != value || key !in old) found += key
    for (key in old.keys) if (key !in new) found += key
    return found
}

private fun <T> differing(
    old: Set<T>,
    new: Set<T>,
): Set<T> = (old - new) + (new - old)

private fun Evidence.shareOwner(
    first: Long?,
    second: Long?,
): Boolean = owners[second].orEmpty().any { it in owners[first].orEmpty() }

/** Null if what changed is not about some records only, and so all are made again. */
private fun Evidence.changedSince(old: Evidence): Dirty? {
    val everywhere = listOf(institutions, strategies, places, feeAccounts, owners)
    if (everywhere != listOf(old.institutions, old.strategies, old.places, old.feeAccounts, old.owners)) return null
    val was = old.decisions
    val accounts = differing(old.accountNames, accountNames)
    val assets = differing(old.assetSymbols, assetSymbols)
    val lines = mutableSetOf<Long>()
    lines += differing(old.exchanged, exchanged)
    lines += differing(old.namingOwner, namingOwner)
    lines += differing(old.through, through)
    lines += differing(old.subLines, subLines)
    lines += differing(old.fees, fees)
    lines += differing(was.amounts, decisions.amounts)
    lines += differing(was.accounts, decisions.accounts)
    lines += differing(was.assets, decisions.assets)
    lines += differing(was.chosen, decisions.chosen)
    lines += differing(was.exchanged, decisions.exchanged)
    lines += differing(old.adoptions.accounts, adoptions.accounts)
    // A name or a code that changed is shown by the lines that a decision or an adoption put there.
    decisions.accounts
        .filterValues { it.value in accounts }
        .keys
        .let(lines::addAll)
    adoptions.accounts
        .filterValues { it in accounts }
        .keys
        .let(lines::addAll)
    decisions.assets
        .filterValues { it.value in assets }
        .keys
        .let(lines::addAll)
    val decided = differing(was.records, decisions.records)
    val records = mutableSetOf<Long>()
    records += decided
    records += differing(old.itemising, itemising)
    records += differing(old.ranges, ranges)
    records += differing(old.voids, voids)
    records += differing(old.adoptions.carried, adoptions.carried)
    adoptions.carried
        .filterValues { carried -> carried.any { it in decided } }
        .keys
        .let(records::addAll)
    return Dirty(lines, records)
}
