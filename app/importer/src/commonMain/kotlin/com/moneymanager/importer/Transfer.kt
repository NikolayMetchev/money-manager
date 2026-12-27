package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Gap
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.Outcome
import com.moneymanager.domain.model.PayPeriod
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val MAX_EVENT_TIME_RANGE = 366.days

class FileBatch(
    val fileName: String,
    val rows: Map<SourceRow, List<String>>,
    val batch: ImportBatch,
    val original: ByteArray,
    val sheets: Map<Int, SheetContent> = emptyMap(),
    val pdf: PdfContent? = null,
    val databaseRows: Map<SourceRow, Set<DatabaseRow>> = emptyMap(),
    val catalogueName: String? = null,
    /** Rows a rule left out, with the reason it gave. They are not imported. */
    val skipped: Map<SourceRow, String> = emptyMap(),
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

/**
 * One save: files to read, sources to remove, restore or erase, and a person's edits and decisions, all applied as one change or
 * not at all. Decisions are withdrawn first, then files are read, then sources change, then edits, typed records and new
 * decisions, so a form can edit an account and decide about the records it just read. [time] says on which device too.
 * What it all means for the transactions is worked out once, at the end.
 */
data class ImportRequest(
    val files: List<FileBatch> = emptyList(),
    val time: ChangeStamp,
    val sourceChanges: Map<SourceKey, SourceChange> = emptyMap(),
    val edits: List<Edit> = emptyList(),
    val decisions: List<RequestDecision> = emptyList(),
    val downloads: List<DownloadBatch> = emptyList(),
    val folderLinks: List<FolderLink> = emptyList(),
    val keepReplacedSources: Set<SourceKey> = emptySet(),
    /** Payments, exchanges, fees and parts that a person typed, saved before the new decisions, which can be about them. */
    val typed: List<TypedRecord> = emptyList(),
    /** The change that this request undoes, which is kept with the change that saving it makes. */
    val undoes: Long? = null,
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
    /** The source said whose account it is. */
    val namesOwner: Boolean = false,
    val subLines: List<SubLine> = emptyList(),
    /** The accounts a claim says the money passed through on its way, in order. */
    val through: List<Via> = emptyList(),
    /** The amount a person typed for this line, if that decision is in force. */
    val correction: Decided<BigDecimal>? = null,
    /** The account and the asset a person said this line is really about, if those decisions are in force. */
    val accountCorrection: Decided<Named>? = null,
    val assetCorrection: Decided<Named>? = null,
    /** A person said that this line is one side of an exchange. */
    val decidedExchange: Boolean = false,
    /** The facts a person chose to believe this line for, and the decision for each. */
    val chosen: Map<ChosenFact, Word> = emptyMap(),
    /** The figures it counts towards. */
    val figures: List<LineFigure> = emptyList(),
    val jsonPaths: List<Place.JsonPath> = emptyList(),
    /** For a fee, the position among its record's lines of the line it was charged to. */
    val feeOf: Int? = null,
) {
    /** [movement] as a person said it is. */
    private val said: Movement
        get() =
            movement.copy(
                account = accountCorrection?.value?.name ?: movement.account,
                accountId = accountCorrection?.value?.id ?: movement.accountId,
                asset = assetCorrection?.value?.name ?: movement.asset,
                assetId = assetCorrection?.value?.id ?: movement.assetId,
                amount = correction?.value ?: movement.amount,
            )

    /** What the source said, and what the person said, when they differ. */
    val variants: List<Movement>
        get() = listOf(movement, said).distinct()

    /** Where a claim can arrive: any account it passes through, as the first of them whose statement we have meets it. */
    val landingVariants: List<Movement>
        get() = variants.flatMap(::landingsOf)

    /** [movement] arriving at each account it passes through, else at its own account. */
    fun landingsOf(movement: Movement): List<Movement> =
        through.map { movement.copy(account = it.account, accountId = it.accountId) }.ifEmpty { listOf(movement) }

    /** Every account a claim can first arrive at. */
    val landings: List<Movement>
        get() = landingsOf(movement)

    /** What a person said, else what the source said. */
    val decidedVariants: List<Movement>
        get() = listOf(said)

    /** Where a claim first arrives: the first account it passes through, else its own account. */
    val landing: Movement
        get() = through.firstOrNull()?.let { movement.copy(account = it.account, accountId = it.accountId) } ?: movement
}

/** An account or an asset, with the name it goes by. */
internal data class Named(
    val id: Long,
    val name: String,
)

internal data class SubLine(
    val description: String,
    val amount: BigDecimal,
    val figures: List<LineFigure> = emptyList(),
)

internal data class Via(
    val accountId: Long?,
    val account: String,
)

private const val HASH = 31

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
    /** The days of the week on which its account's place rests, as bits from Monday. */
    val weekend: Int = SATURDAY_SUNDAY,
    val institution: String? = null,
    /** The strategy that read it, which dates a record the same way every time it lists it. */
    val strategy: String? = null,
    val decided: RecordDecisions = RecordDecisions(),
    /** Why the source says the event did not happen. */
    val voidReason: String? = null,
    /** The order this trade fills. Fills of one order may add up to one trade in another source. */
    val fillOf: OrderNumber? = null,
    val refundOf: Set<TransactionIdentifier> = emptySet(),
    /** What the source says it leaves out. */
    val gaps: List<Gap> = emptyList(),
    /** Figures the source worked out by itself, which move nothing (reconciliation.md, "Stated figures"). */
    val stated: List<Line> = emptyList(),
    /** Its stated balances are all its account holds. */
    val allBalances: Boolean = false,
    val payPeriod: PayPeriod? = null,
    /** A person typed it only to say what an amount was made of. */
    val onlyItemises: Boolean = false,
) {
    /**
     * Matching keys sets and maps by records, and hashing every field each time cost more than the matching itself.
     * Equality is still that of all of them.
     */
    override fun hashCode(): Int = HASH * (HASH * id.hashCode() + source.hashCode()) + date.hashCode()

    /** It speaks for an account. What a person typed as an answer only claims. */
    val speaks: Boolean get() = lines.any { it.standing == Standing.Own }

    /** The date the source gave, and the one a person typed. Either can match. */
    val dates: List<String> by lazy { listOfNotNull(date, decided.time?.value?.date).distinct() }

    val occurred: Moment get() = Moment(date, instant)

    /** [dates], parsed once: matching asks for them for every pair it tries. */
    val days: List<LocalDate> by lazy { dates.map(LocalDate::parse) }

    /** A server may identify the request interval but give no precise event timestamp. */
    val timeRange: ClosedRange<String>? by lazy {
        val start = attributes["Event time range start"]?.toLongOrNull() ?: return@lazy null
        val end = attributes["Event time range end"]?.toLongOrNull() ?: return@lazy null
        val from = Instant.fromEpochMilliseconds(start)
        val to = Instant.fromEpochMilliseconds(end)
        if (to < from || to - from > MAX_EVENT_TIME_RANGE) {
            null
        } else {
            from.toLocalDateTime(TimeZone.UTC).date.toString()..to.toLocalDateTime(TimeZone.UTC).date.toString()
        }
    }

    fun sharesDate(other: Record): Boolean =
        dates.any { it in other.dates || other.timeRange?.contains(it) == true } ||
            other.dates.any { timeRange?.contains(it) == true }

    /** A trade: what one account gave and what it received, all its own lines: two, or a line for each coin of a sweep. */
    val trade: Boolean by lazy {
        val movements = lines.filter { it.feeOf == null }
        movements.size >= 2 && movements.all { it.standing == Standing.Own && it.exchanged }
    }

    /**
     * Money passing through the account it speaks for: in and out again, as two own lines of one account and asset that add up
     * to nothing, between what it says about where the money came from and where it went. Curve's record of a payment.
     */
    val passesThrough: Boolean by lazy {
        val owns = lines.filter { it.standing == Standing.Own && it.feeOf == null }
        owns.size == 2 && owns.none { it.exchanged } && owns[0].movement.sameAccountAs(owns[1].movement) &&
            owns[0].movement.asset == owns[1].movement.asset &&
            (owns[0].movement.amount + owns[1].movement.amount).compareTo(BigDecimal.ZERO) == 0
    }

    /**
     * Of money passing through, the money arriving and the money leaving, each a record of its own for matching: the card's
     * claim meets the first and the shop's record the second. The first is every line up to the first own line: the card's side,
     * whichever way the money went.
     */
    fun halves(): List<Record> {
        if (!passesThrough) return listOf(this)
        val arriving = lines.indexOfFirst { it.standing == Standing.Own && it.feeOf == null }
        val [first, second] = lines.withIndex().partition { [index, line] -> index <= arriving && line.feeOf == null }
        return listOf(copy(lines = first.map { it.value }), copy(lines = second.map { it.value }))
    }

    /**
     * Of a trade, the lines of what was given and received: not one that only pays a fee in a third coin, which is no part of
     * the exchange.
     */
    private val exchangedLines: List<Line> by lazy {
        val owns = lines.filter { it.standing == Standing.Own }
        val exchanged =
            owns.filterNot { line ->
                val fees = lines.filter { fee -> fee.feeOf?.let(lines::getOrNull) === line }
                val totalFees = fees.fold(BigDecimal.ZERO) { sum, fee -> sum + fee.movement.amount }
                fees.isNotEmpty() && (line.movement.amount + totalFees).compareTo(BigDecimal.ZERO) == 0
            }
        exchanged.takeIf { it.size >= 2 } ?: owns
    }

    /** The account the source speaks for. Of a trade, what it gave. Of money passing through, where the money arrived. */
    val own: Line by lazy {
        if (trade) {
            exchangedLines.minBy { it.movement.amount }
        } else if (passesThrough) {
            lines.first { it.standing == Standing.Own && it.feeOf == null }
        } else {
            lines.single {
                it.standing == Standing.Own
            }
        }
    }

    /** What it says about the other side. Of a trade, what its account received. Of money passing through, where it went. */
    val claim: Line by lazy {
        if (passesThrough) {
            lines.last { it.standing == Standing.Claimed && it.feeOf == null }
        } else if (trade) {
            exchangedLines.maxBy { it.movement.amount }
        } else {
            (lines.singleOrNull { it.standing == Standing.Claimed && it.feeOf == null } ?: lines.single { it.standing == Standing.Claimed })
        }
    }

    /** When it happened: its time, else the end of its day, by when everything a date-only statement lists has happened. */
    val moment: Instant get() = instant ?: endOfDay(date)

    /** Half of an exchange whose other half is in another file. */
    val exchangeHalf: Boolean get() = own.exchanged && claim.movement.account == UNIDENTIFIED
}

internal fun recognise(file: FileBatch): List<Record> = recognise(file.batch)

internal fun recognise(batch: ImportBatch): List<Record> =
    batch.records.map { record ->
        val date =
            when (val time = record.time) {
                is EventTime.DateOnly -> time.date
                is EventTime.Exact -> time.instant.toLocalDateTime(TimeZone.UTC).date
            }
        val [statedLines, lines] =
            record.lines
                .map { line ->
                    val charged = (line.account as? LineAccount.FeeOf)?.line
                    val reported = ((charged?.let { record.lines[it].account } ?: line.account) as LineAccount.Reported).record
                    val recognised =
                        runCatching { (recogniseAccount(reported, listOfNotNull(batch.reading.account)) ?: reported).displayName() }
                            .getOrDefault(UNIDENTIFIED)
                    val account = if (charged == null) recognised else feeAccountName(recognised)
                    val knownAssets = batch.entities.filterIsInstance<AssetRecord>()
                    val asset = checkNotNull((recogniseAsset(line.asset, knownAssets) ?: line.asset).displayCode())
                    Line(
                        line.standing,
                        Movement(account, asset, line.amount),
                        line.rows,
                        line.places.filterIsInstance<Place.Cell>(),
                        reportedAccount = reported.takeIf { charged == null },
                        reportedAsset = line.asset,
                        feeOf = charged?.let { index -> record.lines.take(index).count { it.standing !is Standing.Stated } },
                        exchanged = line.exchanged,
                        subLines = line.subLines.map { SubLine(it.description, it.amount, it.figures) },
                        figures = line.figures,
                        jsonPaths = line.places.filterIsInstance<Place.JsonPath>(),
                    )
                }.partition { it.standing is Standing.Stated }
        val completed =
            lines.singleOrNull { it.feeOf == null }?.takeIf { it.exchanged || record.gaps.isNotEmpty() }?.let { half ->
                lines +
                    half.copy(
                        standing = Standing.Claimed,
                        movement = Movement(UNIDENTIFIED, half.movement.asset, -half.movement.amount),
                        cells = emptyList(),
                        reportedAccount = AccountRecord(emptyList(), emptyList()),
                    )
            } ?: lines
        Record(
            batch.source,
            date.toString(),
            record.description,
            completed,
            identifiers = record.identifiers,
            institution = batch.reading.institution,
            strategy = batch.reading.strategy,
            window = batch.matchingWindow?.businessDays,
            instant = (record.time as? EventTime.Exact)?.instant,
            producedAt = batch.producedAt,
            attributes = record.attributes.toMap(),
            voidReason = (record.outcome as? Outcome.Declined)?.reason,
            fillOf = record.fillOf,
            refundOf = record.refundOf,
            gaps = record.gaps,
            stated = statedLines,
            allBalances = record.allBalances,
            payPeriod = record.payPeriod,
        )
    }

internal fun Movement.sameAmountAs(other: Movement): Boolean =
    (if (accountId != null && other.accountId != null) accountId == other.accountId else account == other.account) &&
        (if (assetId != null && other.assetId != null) assetId == other.assetId else asset == other.asset) &&
        amount.compareTo(other.amount) == 0

/** A value a person decided, and the word that decided it, so the latest one wins. */
internal data class Decided<T>(
    val value: T,
    val word: Word,
)

/**
 * A person's word: the decision, and how old what it says is. A copy that a removal made is as old as the decision it says
 * again, so it replaces nothing that was said since.
 */
internal data class Word(
    val decision: Long,
    val age: Long,
) : Comparable<Word> {
    override fun compareTo(other: Word): Int = compareValuesBy(this, other, Word::age, Word::decision)
}

/**
 * When something happened: the date the source wrote, and the instant if it gave a time of day. The earliest is the
 * smallest: on one date, a time that someone gave comes before none.
 */
internal data class Moment(
    val date: String,
    val instant: Instant?,
) : Comparable<Moment> {
    /** What orders the payments of a day in the database: the start of the day in UTC if only the date is known. */
    val timestamp: Long get() = instant?.toEpochMilliseconds() ?: timestampOf(LocalDate.parse(date))
    val dateOnly: Long get() = if (instant == null) 1L else 0L

    override fun compareTo(other: Moment): Int = order.compare(this, other)

    private companion object {
        val order = compareBy<Moment> { it.date }.thenBy(nullsLast(naturalOrder())) { it.instant }
    }
}

/** What a person decided about one record. */
internal data class RecordDecisions(
    val time: Decided<Moment>? = null,
    val description: Decided<String>? = null,
    /** Other records this one is the same event as (true) or not (false). */
    val sameEvent: Map<Long, Decided<Boolean>> = emptyMap(),
    val void: Decided<String>? = null,
    /** A person said that it did happen, by this decision. */
    val happened: Word? = null,
    /** A person said that nobody knows what the difference between the amounts of its event was, by this decision. */
    val differenceUnknown: Long? = null,
)

/** The latest of two decisions about whether two records are one event, or null if nobody decided. */
internal fun sameEvent(
    first: Record,
    second: Record,
): Boolean? =
    listOfNotNull(first.decided.sameEvent[second.id], second.decided.sameEvent[first.id])
        .maxByOrNull { it.word }
        ?.value

/** The last second of [date], in UTC. */
internal fun endOfDay(date: String): Instant = LocalDate.parse(date).plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.UTC) - 1.seconds
