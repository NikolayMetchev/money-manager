package com.moneymanager.database

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How snapshots are written: a value that is absent is left out rather than written as null. */
internal val snapshotJson = Json { explicitNulls = false }

/** The record a dropped line or decision belonged to, so a person can still tell what it was about. */
@Serializable
data class RecordContext(
    val recordId: Long,
    val date: String,
    val description: String,
    val identifiers: List<IdentifierSnapshot>,
)

@Serializable
data class IdentifierSnapshot(
    val type: String,
    val value: String,
)

/**
 * All that a decision said, and what it was about, kept when a new reading lost its target. Nothing in it refers to a row that
 * can go, so it can be shown, and be decided again about another target.
 */
@Serializable
data class LostDecision(
    /** The record it was about, as it was. */
    val record: RecordContext,
    val source: Long,
    /** The lines of that record, as they were. */
    val lines: List<LostLine>,
    /** Which of them it was about, for a decision about a line. */
    val line: Long? = null,
    val decided: List<DecidedDetail>,
    /** The other record of two, such as "these are one". */
    val other: LostRecord? = null,
    /** The sources it is about, so erasing one of them takes this away. */
    val sources: List<Long>,
)

@Serializable
data class LostRecord(
    val record: RecordContext,
    val source: Long,
    val lines: List<LostLine>,
)

@Serializable
data class LostLine(
    val lineId: Long,
    val account: String?,
    val asset: String?,
    val originalAmount: String,
    val standing: String,
    val rows: List<RowSnapshot>,
    val cells: List<CellSnapshot>,
)

/** What a decision is, what it says, and the name of what it says it of, such as a detail or a gap. */
@Serializable
data class DecidedDetail(
    val kind: DecisionKind,
    val value: String,
    val name: String = "",
)

/** What a decision about records can say. */
@Serializable
enum class DecisionKind {
    AMOUNT,
    ACCOUNT,
    ASSET,
    EXCHANGED,
    USE_LINE,
    DATE,
    DESCRIPTION,
    VOID,
    HAPPENED,
    DIFFERENCE_UNKNOWN,
    ADOPT,
    ATTRIBUTE,
    ATTRIBUTE_REMOVED,
    CATEGORY,
    NO_CATEGORY,
    NOTHING_MISSING,
    NO_PAYSLIP,
    ANSWER,
    SAME_EVENT,
    REFUND,
}

@Serializable
data class RowSnapshot(
    val sheet: Long,
    val row: Long,
)

@Serializable
data class CellSnapshot(
    val sheet: Long,
    val row: Long,
    val column: Long,
)

/** A transaction as it stood before a change altered it. */
@Serializable
data class TransactionVersion(
    val date: String,
    /** Null if only the date is known. */
    val time: Long?,
    val description: String,
    val void: String?,
    val category: List<String>?,
    val refundOf: Long?,
    val refunds: List<Long>,
    val attributes: List<AttributeSnapshot>,
    val records: List<RecordSnapshot>,
    val legs: List<LegSnapshot>,
    val lines: List<LineSnapshot>,
) {
    /**
     * This without what a rebuild gives anew: a leg's id is only which lines it rests on, and 10.00 is 10. So two that are
     * equal say the same.
     */
    fun says(): TransactionVersion {
        val order =
            legs.sortedWith(
                compareBy(
                    { it.account },
                    { it.asset },
                    { BigDecimal(it.amount) },
                    { leg -> lines.filter { it.legId == leg.id }.minOfOrNull { it.id } },
                ),
            )
        val places = order.withIndex().associate { [index, leg] -> leg.id to index.toLong() }
        return copy(
            legs = order.map { it.copy(id = places.getValue(it.id), amount = withoutEndingZeros(it.amount)) },
            lines = lines.map { it.copy(amount = withoutEndingZeros(it.amount), legId = it.legId?.let(places::get)) },
        )
    }
}

internal fun withoutEndingZeros(amount: String): String = if ('.' in amount && 'E' !in amount) amount.trimEnd('0').trimEnd('.') else amount

@Serializable
data class RecordSnapshot(
    val id: Long,
    val sourceId: Long,
    val date: String,
    val description: String,
    val attributes: List<AttributeSnapshot>,
)

@Serializable
data class AttributeSnapshot(
    val name: String,
    val value: String,
)

@Serializable
data class LegSnapshot(
    val id: Long,
    val account: String?,
    val asset: String?,
    val amount: String,
    val date: String,
    /** Null if only the date is known. */
    val time: Long?,
    val parts: List<PartSnapshot>,
    /** How an amount that no source states was worked out. */
    val workedOut: String?,
    /** The account that [account] names, for History to lead to it. */
    val accountId: Long?,
)

/** What part of a leg was for, as text: '20' of it was VAT. */
@Serializable
data class PartSnapshot(
    val description: String,
    val amount: String,
)

@Serializable
data class LineSnapshot(
    val id: Long,
    val recordId: Long,
    val standing: String,
    val account: String?,
    val asset: String?,
    val amount: String,
    val legId: Long?,
)

/** A transaction as each change that altered it found it, newest change first. */
data class VersionKept(
    val change: Long,
    val before: TransactionVersion,
)

/** What a transaction was before each change that altered it, and what it is now if it still is. */
data class TransactionVersions(
    val kept: List<VersionKept>,
    val now: TransactionVersion?,
)

/** What a category was: its name, what it is directly below, its path from the top, and whether it was removed. */
@Serializable
data class CategoryState(
    val name: String,
    val parent: Long?,
    val path: List<String>,
    val removed: Boolean,
)

/** What a change did to a category: nothing [before] if it made it. */
@Serializable
data class CategoryChange(
    val before: CategoryState?,
    val after: CategoryState,
)
