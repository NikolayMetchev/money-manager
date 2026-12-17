package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.TransactionIdentifier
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
    val identifiers: Set<TransactionIdentifier> = emptySet(),
    val window: Int? = null,
    val instant: Instant? = null,
) {
    val own: Line get() = lines.single { it.standing == Standing.Own }
    val claim: Line get() = lines.single { it.standing == Standing.Claimed }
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
                val reported = (line.account as LineAccount.Reported).record
                val account =
                    runCatching { (recogniseAccount(reported, listOfNotNull(file.batch.reading.account)) ?: reported).displayName() }
                        .getOrDefault(UNIDENTIFIED)
                val knownAssets = file.batch.entities.filterIsInstance<AssetRecord>()
                val asset = checkNotNull((recogniseAsset(line.asset, knownAssets) ?: line.asset).displayCode())
                Line(line.standing, Movement(account, asset, line.amount), line.rows, line.places.filterIsInstance<Place.Cell>())
            }
        Record(
            file.batch.source,
            date.toString(),
            record.description,
            lines,
            identifiers = record.identifiers,
            window = file.batch.matchingWindow?.businessDays,
            instant = (record.time as? EventTime.Exact)?.instant,
        )
    }

internal fun compare(
    files: List<FileBatch>,
    known: Set<String>,
): List<FileBatch> = files.filter { it.batch.source.value !in known }

internal fun Movement.sameAmountAs(other: Movement): Boolean =
    account == other.account && asset == other.asset && amount.compareTo(other.amount) == 0

internal data class Conclusion(
    val records: List<Record>,
    val legs: List<Movement>,
)

internal fun conclude(records: List<Record>): Conclusion =
    Conclusion(
        records,
        if (records.map { it.own.movement.account }.distinct().size == 1) {
            records.last().lines.map { it.movement }
        } else {
            records.map { it.own.movement }
        },
    )

internal fun checkTransactions(conclusions: List<Conclusion>): List<Conclusion> =
    conclusions.onEach { conclusion ->
        val totals = conclusion.legs.groupBy { it.asset }
        require(
            totals.values.all { legs ->
                legs.fold(BigDecimal.ZERO) { total, leg -> total + leg.amount }.compareTo(BigDecimal.ZERO) == 0
            },
        ) { "A transaction does not balance" }
    }
