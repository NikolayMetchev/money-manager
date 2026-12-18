package com.moneymanager.core.model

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
)

@Serializable
data class ImportRecord(
    val time: EventTime,
    val description: String,
    val identifiers: Set<TransactionIdentifier> = emptySet(),
    val outcome: Outcome = Outcome.Happened,
    val attributes: Map<String, String> = emptyMap(),
    val lines: List<ImportLine>,
)

@Serializable
sealed interface Standing {
    @Serializable
    data object Own : Standing

    @Serializable
    data object Claimed : Standing
}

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
)

/** Part of a line, explained. Its amount has the line's asset and sign. */
@Serializable
data class ImportSubLine(
    val description: String,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
)

/** A movement worked out from the source records. */
@Serializable
data class Leg(
    val account: AccountRecord,
    val asset: AssetRecord,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
)
