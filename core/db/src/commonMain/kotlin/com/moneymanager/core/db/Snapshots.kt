package com.moneymanager.core.db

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

/** A line a new reading dropped, kept with every decision about it. */
@Serializable
internal data class DroppedLine(
    val lineId: Long,
    val recordId: Long,
    val account: String?,
    val asset: String?,
    val originalAmount: String,
    val standing: String,
    val context: RecordContext,
    val sources: List<Long>,
    val details: List<DetailSnapshot>,
    val rows: List<RowSnapshot>,
    val cells: List<CellSnapshot>,
)

@Serializable
internal data class DetailSnapshot(
    val kind: String,
    val value: String?,
)

@Serializable
internal data class RowSnapshot(
    val sheet: Long,
    val row: Long,
)

@Serializable
internal data class CellSnapshot(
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
