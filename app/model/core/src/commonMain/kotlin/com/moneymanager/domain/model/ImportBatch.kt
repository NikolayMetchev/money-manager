package com.moneymanager.domain.model

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class SourceKey(
    val value: String,
)

/** The context in which the strategy read it. */
@Serializable
data class Reading(
    val strategy: String,
    val account: AccountRecord? = null,
    val holder: String? = null,
    val institution: String? = null,
)

@Serializable
sealed interface EventTime {
    @Serializable
    data class Exact(
        val instant: Instant,
    ) : EventTime

    @Serializable
    data class DateOnly(
        val date: LocalDate,
    ) : EventTime
}

@Serializable
sealed interface Outcome {
    @Serializable
    data object Happened : Outcome

    @Serializable
    data class Declined(
        val reason: String,
    ) : Outcome
}

@Serializable
data class MatchingWindow(
    val businessDays: Int,
)

@Serializable
data class TransactionIdentifier(
    val type: String,
    val value: String,
)

@Serializable
data class Unread(
    val row: SourceRow,
    val reason: String,
)

/** Everything one reading says about one source. */
@Serializable
data class ImportBatch(
    val source: SourceKey,
    val comparison: String? = null,
    val producedAt: Instant,
    val reading: Reading,
    val matchingWindow: MatchingWindow? = null,
    val records: List<ImportRecord>,
    val entities: List<EntityRecord> = emptyList(),
    val unread: List<Unread> = emptyList(),
    val catalogue: Boolean = false,
    /** Orders the source reports, filled or not. A trade names the order it fills with [ImportRecord.fillOf]. */
    val orders: List<OrderRecord> = emptyList(),
)

/**
 * Something the source says it leaves out, which only a person may know: "Withdrawal fee". A record with a gap that is
 * [GapKind.PART] of its event may give a single line: what it says moved, and no claim about where the rest went.
 */
@Serializable
data class Gap(
    val name: String,
    val kind: GapKind,
)

/** Whether the answer belongs to the record's own event, or is an event of its own. */
@Serializable
enum class GapKind { PART, EVENT }

@Serializable
data class ImportRecord(
    val time: EventTime,
    val description: String,
    val identifiers: Set<TransactionIdentifier> = emptySet(),
    val outcome: Outcome = Outcome.Happened,
    val attributes: Map<String, String> = emptyMap(),
    val lines: List<ImportLine>,
    /** What the source says is missing, for a person to supply. */
    val gaps: List<Gap> = emptyList(),
    /** The order that this trade filled, or part of it. An order's number is not an identifier of the trade. */
    val fillOf: OrderNumber? = null,
    /** An identifier of the purchase that this refunds. */
    val refundOf: Set<TransactionIdentifier> = emptySet(),
    /** The balances it states are all that its account holds: any asset it leaves out is stated to be zero. */
    val allBalances: Boolean = false,
    /** The days that the record pays for, as a payslip states them. */
    val payPeriod: PayPeriod? = null,
)

/**
 * The days that a record pays for, both included, and the first day of the year that they are counted in: 6 April for a
 * British tax year. A payslip that doesn't say has its pay day as both.
 */
@Serializable
data class PayPeriod(
    val firstDate: LocalDate,
    val lastDate: LocalDate,
    val yearStart: LocalDate,
)

/** What a source says about an order: what to buy or sell, and at which price. It moves no money. */
@Serializable
data class OrderRecord(
    val number: OrderNumber,
    val account: AccountRecord,
    val placedAt: Instant,
    val side: OrderSide,
    val asset: AssetRecord,
    /** What it is paid in. */
    val against: AssetRecord,
    val state: OrderState,
    val quantity: OrderQuantity? = null,
    /** The worst price accepted for one unit of [asset], in [against]. An order at any price has none. */
    @Serializable(with = LedgerDecimalSerializer::class)
    val limit: BigDecimal? = null,
    val attributes: Map<String, String> = emptyMap(),
    val places: List<Place> = emptyList(),
)

/** "Binance order number" and its value. */
@Serializable
data class OrderNumber(
    val type: String,
    val value: String,
)

@Serializable
enum class OrderSide { BUY, SELL }

@Serializable
enum class OrderState { OPEN, FILLED, PARTLY_FILLED, CANCELLED, REJECTED }

/** How much was asked for: of what is bought or sold, or of what it is paid in. */
@Serializable
data class OrderQuantity(
    val measuredIn: OrderMeasure,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
)

@Serializable
enum class OrderMeasure { ASSET, AGAINST }

@Serializable
sealed interface Standing {
    @Serializable
    data object Own : Standing

    @Serializable
    data object Claimed : Standing

    /** Not a movement but a figure the source worked out by itself: a balance, a worth or a total. It never supports a leg. */
    @Serializable
    data class Stated(
        val figure: StatedFigure,
    ) : Standing
}

@Serializable
sealed interface StatedFigure {
    /** The line is the balance of its account at [at], else at the record's time. */
    @Serializable
    data class Balance(
        val at: Instant? = null,
    ) : StatedFigure

    /** The line is what its account is worth at [at], else at the record's time: an opinion, never added to a balance. */
    @Serializable
    data class Worth(
        val at: Instant? = null,
    ) : StatedFigure

    /** The line is the total of [figure] (a figure of its subject) over the period [from] to [to]: the income tax of a tax year so far. */
    @Serializable
    data class Total(
        val figure: LineFigure,
        val from: Instant,
        val to: Instant,
    ) : StatedFigure
}

/** What a line counts towards, in the words a stated total uses: "Income tax" of "Acme #42". */
@Serializable
data class LineFigure(
    val subject: String,
    val figure: String,
)

@Serializable
sealed interface LineAccount {
    @Serializable
    data class Reported(
        val record: AccountRecord,
    ) : LineAccount

    @Serializable
    data class FeeOf(
        val line: Int,
    ) : LineAccount
}

@Serializable
data class ImportLine(
    val standing: Standing,
    val account: LineAccount,
    val asset: AssetRecord,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
    /** A rule can supply the amount, in which case there is still a row to open. */
    val rows: Set<SourceRow>,
    val places: List<Place>,
    /** One side of an exchange. What a record exchanges doesn't have to add up to zero. */
    val exchanged: Boolean = false,
    /** Parts of the line the document explains: a payslip's overtime, an item on a receipt. */
    val subLines: List<ImportSubLine> = emptyList(),
    /**
     * The figures the line counts towards. It can be more than one: what is given up for a pension is part of the gross
     * pay, and has a figure of its own.
     */
    val figures: List<LineFigure> = emptyList(),
)

/** Part of a line, explained. Its amount has the line's asset and sign. */
@Serializable
data class ImportSubLine(
    val description: String,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
    val figures: List<LineFigure> = emptyList(),
)

/** A movement worked out from the source records. */
@Serializable
data class Leg(
    val account: AccountRecord,
    val asset: AssetRecord,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
)
