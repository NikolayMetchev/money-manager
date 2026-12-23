package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.IdentifierSnapshot
import com.moneymanager.core.db.RecordContext
import com.moneymanager.core.db.dropCorrectedLine
import com.moneymanager.core.db.saveUnpairedRecordDecision
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.sql.RecordStatedKinds
import com.moneymanager.core.model.LineFigure
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.StatedFigure
import com.moneymanager.core.model.TransactionIdentifier
import kotlin.time.Instant

internal suspend fun MoneyManagerDatabase.storedRecords(
    source: Long,
    key: SourceKey,
): List<Record> {
    val ledger = this.ledgerQueries
    val identifiers =
        this.matchingEvidenceQueries
            .allIdentifiers()
            .awaitAsList()
            .groupBy { it.record_id }
    return ledger.sourceRecords(source).awaitAsList().map { record ->
        val kinds = reconciliationQueries.recordStatedKinds(record.id).awaitAsList().associateBy { it.id }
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
                            .map { SourceRow(it.sheet.toInt(), it.row_number.toInt()) }
                            .toSet(),
                        ledger.lineCells(line.id).awaitAsList().map {
                            Place.Cell(it.sheet.toInt(), it.row_number.toInt(), it.column_number.toInt())
                        },
                        line.id,
                    )
                }.partition { it.standing is Standing.Stated }
        Record(
            key,
            record.event_date,
            record.description,
            lines,
            record.id,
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

internal suspend fun MoneyManagerDatabase.prepareReplacement(
    source: Long,
    stored: List<Record>,
    incoming: List<Record>,
    coordinatesValid: Boolean,
    change: Long,
): List<Record> {
    val decided =
        stored
            .filter { record ->
                decisionsQueries.recordDecisions(record.id).awaitAsList().isNotEmpty() ||
                    (record.lines + record.stated).any { decisionsQueries.lineDecisionDetails(it.id).awaitAsList().isNotEmpty() }
            }.map { it.id }
            .toSet()
    val pairs = pairRecords(stored, incoming, coordinatesValid, decided)
    val byId = stored.associateBy { it.id }
    for (record in stored) {
        if (record.id !in pairs.values) {
            for (line in record.lines + record.stated) dropCorrectedLine(line.id, change, recordContext(record))
            for (decision in decisionsQueries.recordDecisions(record.id).awaitAsList()) {
                decisionsQueries.linkDecisionSource(decision, source)
                saveUnpairedRecordDecision(decision, change, recordContext(record))
                decisionsQueries.clearRecordTarget(decision)
                decisionsQueries.clearSameEventTarget(decision)
                decisionsQueries.clearRefundTarget(decision)
                decisionsQueries.clearGapAnswerTarget(decision)
            }
            ledgerQueries.removeRecord(record.id)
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
                ledgerQueries.clearLineRows(line.id)
                entitiesQueries.clearLineAccountReport(line.id)
                entitiesQueries.clearLineAccount(line.id)
                entitiesQueries.clearLineThrough(line.id)
                assetsQueries.clearLineAssetReport(line.id)
                assetsQueries.clearLineAsset(line.id)
            }
        }
        ledgerQueries.parkLines(previous.id)
        ledgerQueries.clearRecordAttributes(previous.id)
        ledgerQueries.clearRecordIdentifiers(previous.id)
        ledgerQueries.clearRecordWindow(previous.id)
        ledgerQueries.clearRecordInstant(previous.id)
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
    ): Boolean = sameStanding(old.standing, new.standing) && old.cells.isNotEmpty() && old.cells.toSet() == new.cells.toSet()
    return next.map { line ->
        val old = previous.singleOrNull { supports(it, line) }
        if (old != null && next.count { supports(old, it) } == 1) line.copy(id = old.id) else line
    }
}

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
    RecordContext(record.id, record.date, record.description, record.identifiers.map { IdentifierSnapshot(it.type, it.value) })
