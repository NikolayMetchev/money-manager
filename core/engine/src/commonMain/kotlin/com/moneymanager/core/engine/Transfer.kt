package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.TransactionIdentifier
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Instant

class FileBatch(
    val fileName: String,
    val rows: Map<SourceRow, List<String>>,
    val batch: ImportBatch,
    val original: ByteArray,
    val sheets: Map<Int, SheetContent> = emptyMap(),
    val pdf: PdfContent? = null,
    val databaseRows: Map<SourceRow, Set<DatabaseRow>> = emptyMap(),
)

@Serializable
data class SheetContent(
    val name: String,
    val columns: List<String>,
)

@Serializable
data class DatabaseRow(
    val table: String,
    val key: String,
)

@Serializable
enum class PdfMethod { PARSED, OCR, TYPED }

@Serializable
data class PdfLineBox(
    val left: Long,
    val top: Long,
    val right: Long,
    val bottom: Long,
)

@Serializable
data class PdfTextLine(
    val text: String,
    val box: PdfLineBox? = null,
)

@Serializable
data class PdfPageContent(
    val method: PdfMethod,
    val tool: String?,
    val lines: List<PdfTextLine>,
)

@Serializable
data class PdfLineAddress(
    val page: Int,
    val line: Int,
)

@Serializable
data class PdfContent(
    val pages: List<PdfPageContent>,
    val cellOrigins: Map<Place.Cell, PdfLineAddress>,
)

data class ImportRequest(
    val files: List<FileBatch>,
    val time: Instant,
)

internal data class Movement(
    val account: String,
    val asset: String,
    val amount: BigDecimal,
    val accountId: Long? = null,
    val assetId: Long? = null,
)

internal data class Line(
    val standing: Standing,
    val movement: Movement,
    val rows: Set<SourceRow> = emptySet(),
    val cells: List<Place.Cell> = emptyList(),
    val id: Long = 0,
    val reportedAccount: AccountRecord? = null,
    val reportedAsset: AssetRecord? = null,
    val exchanged: Boolean = false,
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
    val producedAt: Instant? = null,
    val attributes: Map<String, String> = emptyMap(),
    val holidays: Set<LocalDate> = emptySet(),
    val institution: String? = null,
) {
    val own: Line get() = lines.single { it.standing == Standing.Own }
    val claim: Line get() = lines.single { it.standing == Standing.Claimed }

    /** Half of an exchange whose other half is in another file. */
    val exchangeHalf: Boolean get() = own.exchanged && claim.movement.account == UNIDENTIFIED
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
                Line(
                    line.standing,
                    Movement(account, asset, line.amount),
                    line.rows,
                    line.places.filterIsInstance<Place.Cell>(),
                    reportedAccount = reported,
                    reportedAsset = line.asset,
                    exchanged = line.exchanged,
                )
            }
        val completed =
            lines.singleOrNull()?.takeIf { it.exchanged }?.let { half ->
                lines +
                    half.copy(
                        standing = Standing.Claimed,
                        movement = Movement(UNIDENTIFIED, half.movement.asset, -half.movement.amount),
                        cells = emptyList(),
                        reportedAccount = AccountRecord(emptyList(), emptyList()),
                    )
            } ?: lines
        Record(
            file.batch.source,
            date.toString(),
            record.description,
            completed,
            identifiers = record.identifiers,
            institution = file.batch.reading.institution,
            window = file.batch.matchingWindow?.businessDays,
            instant = (record.time as? EventTime.Exact)?.instant,
            producedAt = file.batch.producedAt,
            attributes = record.attributes.toMap(),
        )
    }

internal fun Movement.sameAmountAs(other: Movement): Boolean =
    (if (accountId != null && other.accountId != null) accountId == other.accountId else account == other.account) &&
        (if (assetId != null && other.assetId != null) assetId == other.assetId else asset == other.asset) &&
        amount.compareTo(other.amount) == 0

internal data class Conclusion(
    val records: List<Record>,
    val legs: List<Movement>,
)

internal fun checkTransactions(conclusions: List<Conclusion>): List<Conclusion> =
    conclusions.onEach { conclusion ->
        val exchanged =
            conclusion.records
                .flatMap { it.lines }
                .filter { it.exchanged }
                .map { it.movement.assetId to it.movement.asset }
                .toSet()
        val totals = conclusion.legs.groupBy { it.assetId to it.asset }.filterKeys { it !in exchanged }
        require(
            totals.values.all { legs ->
                legs.fold(BigDecimal.ZERO) { total, leg -> total + leg.amount }.compareTo(BigDecimal.ZERO) == 0
            },
        ) { "A transaction does not balance" }
    }
