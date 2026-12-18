package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.dropCorrectedLine
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.TransactionIdentifier
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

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
        val lines =
            ledger.recordLines(record.id).awaitAsList().map { line ->
                Line(
                    if (line.standing == "OWN") Standing.Own else Standing.Claimed,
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
            }
        Record(
            key,
            record.event_date,
            record.description,
            lines,
            record.id,
            identifiers[record.id].orEmpty().map { TransactionIdentifier(it.name, it.identifier_value) }.toSet(),
        )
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
                    record.lines.any { decisionsQueries.lineDecisionDetails(it.id).awaitAsList().isNotEmpty() }
            }.map { it.id }
            .toSet()
    val pairs = pairRecords(stored, incoming, coordinatesValid, decided)
    val byId = stored.associateBy { it.id }
    for (record in stored) {
        if (record.id !in pairs.values) {
            for (line in record.lines) dropCorrectedLine(line.id, change, recordContext(record))
            for (decision in decisionsQueries.recordDecisions(record.id).awaitAsList()) {
                decisionsQueries.linkDecisionSource(decision, source)
                val content =
                    buildJsonObject {
                        put("recordId", record.id)
                        put("description", record.description)
                        put("date", record.date)
                    }
                decisionsQueries.saveUnpairedDecision(decision, change, content.toString())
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
        val lines = pairLines(previous, record, coordinatesValid)
        for (line in previous.lines) {
            if (lines.none { it.id == line.id }) {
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
        record.copy(id = previous.id, lines = lines)
    }
}

private fun pairLines(
    previous: Record,
    next: Record,
    coordinatesValid: Boolean,
): List<Line> {
    if (!coordinatesValid) return next.lines

    fun supports(
        old: Line,
        new: Line,
    ): Boolean = old.standing == new.standing && old.cells.isNotEmpty() && old.cells.toSet() == new.cells.toSet()
    return next.lines.map { line ->
        val old = previous.lines.singleOrNull { supports(it, line) }
        if (old != null && next.lines.count { supports(old, it) } == 1) line.copy(id = old.id) else line
    }
}

private fun recordContext(record: Record): String =
    buildJsonObject {
        put("recordId", record.id)
        put("date", record.date)
        put("description", record.description)
        putJsonArray("identifiers") {
            for (identifier in record.identifiers) {
                addJsonObject {
                    put("type", identifier.type)
                    put("value", identifier.value)
                }
            }
        }
    }.toString()
