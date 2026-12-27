package com.moneymanager.importer

import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.importengineapi.DatabaseRow
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.PdfContent
import com.moneymanager.importengineapi.SheetContent
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

internal data class ReadingIdentity(
    val layout: String,
    val content: String,
)

@Serializable
private data class Layout(
    val rows: List<Row>,
    val sheets: List<Pair<Int, SheetContent>>,
    val pdf: PdfContent?,
    val databaseRows: List<Pair<SourceRow, List<DatabaseRow>>>,
)

@Serializable
private data class Row(
    val address: SourceRow,
    val values: List<String>,
)

private val rowOrder = compareBy<SourceRow> { it.sheet }.thenBy { it.row }
private val json =
    Json {
        allowStructuredMapKeys = true
        classDiscriminator = "kindOfValue"
    }

internal suspend fun FileBatch.readingIdentity(): ReadingIdentity {
    val layout =
        Layout(
            rows.entries.sortedWith(compareBy(rowOrder) { it.key }).map { Row(it.key, it.value) },
            sheets.entries.sortedBy { it.key }.map { it.key to it.value },
            pdf?.let { content ->
                content
                    .copy(
                        cellOrigins =
                            content.cellOrigins.entries
                                .sortedWith(compareBy({ it.key.sheet }, { it.key.row }, { it.key.column }))
                                .associate { it.key to it.value },
                    )
            },
            databaseRows.entries
                .sortedWith(
                    compareBy(rowOrder) {
                        it.key
                    },
                ).map { it.key to it.value.sortedWith(compareBy(DatabaseRow::table, DatabaseRow::key)) },
        )
    return ReadingIdentity(hash(json.encodeToString(layout)), hash(json.encodeToString<ImportBatch>(batch.canonical())))
}

/** As [FileBatch.readingIdentity], of what a download's responses were read as, and where in them. */
internal suspend fun DownloadBatch.readingIdentity(): String {
    val places =
        items.entries
            .sortedWith(compareBy(rowOrder) { it.key })
            .map { it.key to it.value }
    return hash(json.encodeToString<ImportBatch>(batch.canonical()) + json.encodeToString(places))
}

private fun ImportBatch.canonical(): ImportBatch =
    copy(
        producedAt = Instant.DISTANT_PAST,
        records =
            records.map { record ->
                record.copy(
                    identifiers = record.identifiers.sortedWith(compareBy({ it.type }, { it.value })).toSet(),
                    attributes =
                        record.attributes.entries
                            .sortedBy { it.key }
                            .associate { it.key to it.value },
                    lines = record.lines.map { it.copy(rows = it.rows.sortedWith(rowOrder).toSet()) },
                )
            },
        unread = unread.sortedWith(compareBy(rowOrder) { it.row }),
    )

private suspend fun hash(text: String): String =
    CryptographyProvider.Default
        .get(SHA256)
        .hasher()
        .hash(text.encodeToByteArray())
        .toHexString()
