package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Outcome
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

class FileBatch(
    val fileName: String,
    val rows: Map<SourceRow, List<String>>,
    val batch: ImportBatch,
    val original: ByteArray? = null,
)

data class ImportRequest(
    val files: List<FileBatch>,
    val time: Instant,
)

internal data class Movement(
    val account: String,
    val asset: String,
    val amount: BigDecimal,
)

internal data class Line(
    val standing: Standing,
    val movement: Movement,
    val rows: Set<SourceRow> = emptySet(),
    val cells: List<Place.Cell> = emptyList(),
    val id: Long = 0,
)

internal data class Record(
    val source: SourceKey,
    val date: String,
    val description: String,
    val lines: List<Line>,
    val id: Long = 0,
) {
    val own: Line get() = lines.single { it.standing == Standing.Own }
    val claim: Line get() = lines.single { it.standing == Standing.Claimed }
}

internal fun checkBatches(request: ImportRequest): List<FileBatch> {
    require(
        request.files
            .map { it.batch.source }
            .toSet()
            .size == request.files.size,
    ) { "A file occurs twice in the request" }
    return request.files.onEach { file ->
        require(
            file.batch.source.value
                .isNotBlank() && file.fileName.isNotBlank(),
        )
        require(file.batch.comparison == null && file.batch.entities.isEmpty())
        require(file.batch.unread.isEmpty()) { "The file contains unread rows" }
        for (record in file.batch.records) {
            require(record.outcome == Outcome.Happened)
            require(record.lines.size == 2 && record.lines.count { it.standing == Standing.Own } == 1)
            for (line in record.lines) {
                require(line.rows.isNotEmpty() && file.rows.keys.containsAll(line.rows)) { "Missing source row" }
                for (place in line.places) {
                    require(place is Place.Cell)
                    val row = SourceRow(place.sheet, place.row)
                    require(row in line.rows && !file.rows[row]?.getOrNull(place.column).isNullOrEmpty()) { "Missing input cell" }
                }
            }
        }
    }
}

internal fun recognise(file: FileBatch): List<Record> =
    file.batch.records.map { record ->
        val date =
            when (val time = record.time) {
                is EventTime.DateOnly -> time.date
                is EventTime.Exact -> time.instant.toLocalDateTime(TimeZone.UTC).date
            }
        val lines =
            record.lines.map { line ->
                val account =
                    (line.account as LineAccount.Reported)
                        .record.names
                        .first()
                        .value
                val asset =
                    line.asset.identifiers
                        .map { it.value }
                        .filterIsInstance<AssetIdentifier.CurrencyCode>()
                        .single()
                        .code
                Line(line.standing, Movement(account, asset, line.amount), line.rows, line.places.filterIsInstance<Place.Cell>())
            }
        Record(file.batch.source, date.toString(), record.description, lines)
    }

internal fun compare(
    files: List<FileBatch>,
    known: Set<String>,
): List<FileBatch> = files.filter { it.batch.source.value !in known }

internal fun match(records: List<Record>): List<List<Record>> {
    val sameDay = records.groupBy { it.date }
    val possible =
        records.associateWith { record ->
            sameDay.getValue(record.date).filter { other ->
                record.source != other.source &&
                    record.own.movement.sameAmountAs(other.claim.movement) &&
                    record.claim.movement.sameAmountAs(other.own.movement)
            }
        }
    val matched = mutableSetOf<Record>()
    return records.mapNotNull { record ->
        if (!matched.add(record)) return@mapNotNull null
        val partner = possible.getValue(record).singleOrNull()
        if (partner != null && possible.getValue(partner).singleOrNull() == record) {
            matched.add(partner)
            listOf(record, partner)
        } else {
            listOf(record)
        }
    }
}

internal fun Movement.sameAmountAs(other: Movement): Boolean =
    account == other.account && asset == other.asset && amount.compareTo(other.amount) == 0

internal data class Conclusion(
    val records: List<Record>,
    val legs: List<Movement>,
)

internal fun conclude(records: List<Record>): Conclusion =
    Conclusion(records, if (records.size == 1) records.single().lines.map { it.movement } else records.map { it.own.movement })

internal fun checkTransactions(conclusions: List<Conclusion>): List<Conclusion> =
    conclusions.onEach { conclusion ->
        val totals = conclusion.legs.groupBy { it.asset }
        require(
            totals.values.all { legs ->
                legs.fold(BigDecimal.ZERO) { total, leg -> total + leg.amount }.compareTo(BigDecimal.ZERO) == 0
            },
        ) { "A transaction does not balance" }
    }
