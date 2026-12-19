package com.moneymanager.core.db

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
internal data class TransactionVersion(
    val date: String,
    val description: String,
    val void: String?,
    val category: List<String>?,
    val refundOf: Long?,
    val refunds: List<Long>,
    val attributes: List<AttributeSnapshot>,
    val records: List<RecordSnapshot>,
    val legs: List<LegSnapshot>,
    val lines: List<LineSnapshot>,
)

@Serializable
internal data class RecordSnapshot(
    val id: Long,
    val sourceId: Long,
    val date: String,
    val description: String,
    val attributes: List<AttributeSnapshot>,
)

@Serializable
internal data class AttributeSnapshot(
    val name: String,
    val value: String,
)

@Serializable
internal data class LegSnapshot(
    val id: Long,
    val account: String?,
    val asset: String?,
    val amount: String,
)

@Serializable
internal data class LineSnapshot(
    val id: Long,
    val recordId: Long,
    val standing: String,
    val account: String?,
    val asset: String?,
    val amount: String,
    val legId: Long?,
)
