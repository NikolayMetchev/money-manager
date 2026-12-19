package com.moneymanager.core.model

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

data class SourceKey(
    val value: String,
)

/** The context in which the strategy read it. */
data class Reading(
    val strategy: String,
    val account: AccountRecord? = null,
    val holder: String? = null,
    val institution: String? = null,
)

sealed interface EventTime {
    data class Exact(
        val instant: Instant,
    ) : EventTime

    data class DateOnly(
        val date: LocalDate,
    ) : EventTime
}

sealed interface Outcome {
    data object Happened : Outcome

    data class Declined(
        val reason: String,
    ) : Outcome
}

data class MatchingWindow(
    val businessDays: Int,
)

data class TransactionIdentifier(
    val type: String,
    val value: String,
)

data class Unread(
    val row: SourceRow,
    val reason: String,
)

/** Everything one reading says about one source. */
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

data class ImportRecord(
    val time: EventTime,
    val description: String,
    val identifiers: Set<TransactionIdentifier> = emptySet(),
    val outcome: Outcome = Outcome.Happened,
    val attributes: Map<String, String> = emptyMap(),
    val lines: List<ImportLine>,
)

sealed interface Standing {
    data object Own : Standing

    data object Claimed : Standing
}

sealed interface LineAccount {
    data class Reported(
        val record: AccountRecord,
    ) : LineAccount

    data class FeeOf(
        val line: Int,
    ) : LineAccount
}

data class ImportLine(
    val standing: Standing,
    val account: LineAccount,
    val asset: AssetRecord,
    val amount: BigDecimal,
    /** A rule can supply the amount, in which case there is still a row to open. */
    val rows: Set<SourceRow>,
    val places: List<Place>,
)

/** A movement worked out from the source records. */
data class Leg(
    val account: AccountRecord,
    val asset: AssetRecord,
    val amount: BigDecimal,
)
