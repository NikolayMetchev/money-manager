package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.IdentifierSnapshot
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.RecordContext
import com.moneymanager.database.dropCorrectedLine
import com.moneymanager.database.saveUnpairedRecordDecision
import com.moneymanager.database.sql.read.decisions.RecordStatedKinds
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.pairRecords
import kotlin.time.Instant

internal suspend fun LedgerDatabase.storedRecords(
    source: Long,
    key: SourceKey,
): List<Record> {
    val ledger = read.ledgerQueries
    val identifiers =
        this.read.matchingEvidenceQueries
            .allIdentifiers()
            .awaitAsList()
            .groupBy { it.record_id }
    val paths = storedJsonPaths(source)
    return ledger.sourceRecords(source).awaitAsList().map { record ->
        val kinds =
            read.reconciliationQueries
                .recordStatedKinds(record.id)
                .awaitAsList()
                .associateBy { it.id }
        val [stated, lines] =
            ledger
                .recordLines(record.id)
                .awaitAsList()
                .map { line ->
                    Line(
                        when (line.standing) {
                            "OWN" -> Standing.Own
                            "STATED" -> Standing.Stated(storedFigure(kinds.getValue(line.id)))
                            else -> Standing.Claimed
                        },
                        Movement(line.account, line.asset, BigDecimal(line.amount)),
                        ledger
                            .lineRows(line.id)
                            .awaitAsList()
                            // By hand until a Mappie release has Mr-Mappie/mappie#470 and #472: its mapper would not work on Wasm.
                            .map { SourceRow(it.sheet.toInt(), it.row_number.toInt()) }
                            .toSet(),
                        // By hand until a Mappie release has Mr-Mappie/mappie#470 and #472: its mapper would not work on Wasm.
                        ledger.lineCells(line.id).awaitAsList().map {
                            Place.Cell(it.sheet.toInt(), it.row_number.toInt(), it.column_number.toInt())
                        },
                        line.id,
                        jsonPaths = paths[line.id].orEmpty(),
                    )
                }.partition { it.standing is Standing.Stated }
        Record(
            key,
            record.event_date,
            record.description,
            lines,
            record.id,
            // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
            identifiers[record.id].orEmpty().map { TransactionIdentifier(it.name, it.identifier_value) }.toSet(),
            stated = stated,
        )
    }
}

/** The kind of a stored stated figure, enough to pair it with a new reading's. Its times are not needed for that. */
private fun storedFigure(kind: RecordStatedKinds): StatedFigure =
    when (kind.kind) {
        "BALANCE" -> {
            StatedFigure.Balance()
        }

        "WORTH" -> {
            StatedFigure.Worth()
        }

        else -> {
            StatedFigure
                .Total(LineFigure(checkNotNull(kind.subject), checkNotNull(kind.figure)), Instant.DISTANT_PAST, Instant.DISTANT_PAST)
        }
    }

internal suspend fun LedgerDatabase.prepareReplacement(
    stored: List<Record>,
    incoming: List<Record>,
    coordinatesValid: Boolean,
    change: Long,
): List<Record> {
    val decided =
        stored
            .filter { record ->
                read.decisionsQueries
                    .recordDecisions(record.id)
                    .awaitAsList()
                    .isNotEmpty() ||
                    (record.lines + record.stated).any {
                        read.decisionsQueries
                            .lineDecisionDetails(it.id)
                            .awaitAsList()
                            .isNotEmpty()
                    }
            }.map { it.id }
            .toSet()
    val pairs = pairRecords(stored, incoming, coordinatesValid, decided)
    val byId = stored.associateBy { it.id }
    for (record in stored) {
        if (record.id !in pairs.values) {
            // The decisions first, while the lines that they are about are all there to be kept with them.
            for (decision in read.decisionsQueries.recordDecisions(record.id).awaitAsList()) {
                saveUnpairedRecordDecision(decision, change, recordContext(record))
            }
            for (line in record.lines + record.stated) dropCorrectedLine(line.id, change, recordContext(record))
            write.ledgerQueries.removeRecord(record.id)
        }
    }
    return incoming.mapIndexed { index, record ->
        val previous = pairs[index]?.let(byId::getValue) ?: return@mapIndexed record
        val lines = pairLines(previous.lines, record.lines, coordinatesValid)
        val stated = pairLines(previous.stated, record.stated, coordinatesValid)
        for (line in previous.lines + previous.stated) {
            if ((lines + stated).none { it.id == line.id }) {
                dropCorrectedLine(line.id, change, recordContext(previous))
            } else {
                write.ledgerQueries.clearLineRows(line.id)
                write.entitiesQueries.clearLineAccountReport(line.id)
                write.entitiesQueries.clearLineAccount(line.id)
                write.entitiesQueries.clearLineThrough(line.id)
                write.assetsQueries.clearLineAssetReport(line.id)
                write.assetsQueries.clearLineAsset(line.id)
            }
        }
        write.ledgerQueries.parkLines(previous.id)
        write.ledgerQueries.clearRecordAttributes(previous.id)
        write.ledgerQueries.clearRecordIdentifiers(previous.id)
        write.ledgerQueries.clearRecordWindow(previous.id)
        write.ledgerQueries.clearRecordInstant(previous.id)
        record.copy(id = previous.id, lines = lines, stated = stated)
    }
}

private fun pairLines(
    previous: List<Line>,
    next: List<Line>,
    coordinatesValid: Boolean,
): List<Line> {
    if (!coordinatesValid) return next

    fun supports(
        old: Line,
        new: Line,
    ): Boolean {
        val places = old.cells + old.jsonPaths
        return sameStanding(old.standing, new.standing) && places.isNotEmpty() && places.toSet() == (new.cells + new.jsonPaths).toSet()
    }

    // The lines of one item of a download are all at its place, so their amounts tell them apart.
    fun alike(
        old: Line,
        new: Line,
    ): Boolean = supports(old, new) && (old.jsonPaths.isEmpty() || old.movement.sameAmount(new.movement))
    return next.map { line ->
        val old = previous.singleOrNull { supports(it, line) } ?: previous.singleOrNull { it.jsonPaths.isNotEmpty() && alike(it, line) }
        // Only the line that is alike takes the id, so that two never share one.
        if (old != null && alike(old, line) && next.count { alike(old, it) } == 1) line.copy(id = old.id) else line
    }
}

private fun Movement.sameAmount(other: Movement): Boolean = asset == other.asset && amount.compareTo(other.amount) == 0

/** The same standing; for stated figures, the same kind of figure, whenever it holds. */
private fun sameStanding(
    old: Standing,
    new: Standing,
): Boolean {
    if (old !is Standing.Stated || new !is Standing.Stated) return old == new
    val [oldFigure, newFigure] = listOf(old.figure, new.figure)
    return if (oldFigure is StatedFigure.Total && newFigure is StatedFigure.Total) {
        oldFigure.figure == newFigure.figure
    } else {
        oldFigure::class == newFigure::class
    }
}

internal fun recordContext(record: Record) =
    // By hand until a Mappie release has Mr-Mappie/mappie#470: its mapper would not link on Wasm.
    RecordContext(record.id, record.date, record.description, record.identifiers.map { IdentifierSnapshot(it.type, it.value) })
