package com.moneymanager.importdirectory

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.Replacement
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.importengineapi.FileBatch

/** What a row holds, by column. Rows are compared by it, as a PDF's are numbered by the rules that read them. */
private typealias Cells = Map<Int, String>

/**
 * Why saving [file], a new reading of the bytes of the stored [source], would lose what rows of it already gave because they
 * can't be read now, or null when it wouldn't. A row that a rule skips is read, so removing what it gave is meant.
 */
internal suspend fun MoneyManagerDatabase.lostRows(
    source: Long,
    file: FileBatch,
): String? {
    if (file.batch.unread.isEmpty()) return null
    val rows = storedRows(source)
    val unread = unreadRows(file).toMap()
    val all =
        file.rows.values
            .map(::filled)
            .toSet()
    val lost = rows.filter { it.imported }.map { it.cells }.filter { it in unread || it !in all }
    if (lost.isEmpty()) return null
    val reason = lost.firstNotNullOfOrNull { unread[it] } ?: unread.values.first()
    return "${lost.size} row(s) that were read before can't be read now: $reason"
}

/**
 * Why taking the new version of a file would lose something: it has rows that can't be read, and that weren't already
 * unread in the old one. Whether such a row was in the old one, read, can't be told once a cell of it differs. Null when
 * there are none.
 */
internal suspend fun MoneyManagerDatabase.newlyUnread(replacement: Replacement): String? {
    val now =
        replacement.file?.let(::unreadRows)
            ?: replacement.stored?.let { unreadRows(it) }.orEmpty()
    if (now.isEmpty()) return null
    val before = unreadRows(replacement.previousSource).groupingBy { it.first }.eachCount()
    val news =
        now
            .groupBy({ it.first }, { it.second })
            .flatMap { [cells, reasons] -> reasons.drop(before[cells] ?: 0) }
    return news.firstOrNull()?.let { "${news.size} row(s) of the new version can't be read: $it" }
}

private class StoredRow(
    val cells: Cells,
    val imported: Boolean,
    val reason: String?,
)

private suspend fun MoneyManagerDatabase.storedRows(source: Long): List<StoredRow> {
    val results = filesQueries.rowResults(source).awaitAsList()
    val cells =
        results
            .map { it.sheet }
            .distinct()
            .flatMap { sheet ->
                filesQueries
                    .sheetCells(source, sheet, 0, Long.MAX_VALUE)
                    .awaitAsList()
                    .groupBy { sheet to it.row_number }
                    .map { [row, values] -> row to values.associate { it.column_number.toInt() to it.value_ } }
            }.toMap()
    return results.map { StoredRow(cells[it.sheet to it.row_number].orEmpty(), it.imported, it.reason) }
}

/** The rows of a stored file that couldn't be read, and why. */
private suspend fun MoneyManagerDatabase.unreadRows(source: Long): List<Pair<Cells, String>> =
    storedRows(source).mapNotNull { row -> row.reason?.let { row.cells to it } }

private fun unreadRows(file: FileBatch): List<Pair<Cells, String>> =
    file.batch.unread.map { filled(file.rows.getValue(it.row)) to it.reason }

private fun filled(values: List<String>): Cells =
    values
        .withIndex()
        .filter { it.value.isNotEmpty() }
        .associate { it.index to it.value }

/** As [lostRows], for a new reading of the responses of the stored download [source]. */
internal suspend fun MoneyManagerDatabase.lostItems(
    source: Long,
    download: DownloadBatch,
): String? {
    if (download.batch.unread.isEmpty()) return null
    val requests = downloadsQueries.requestIds(source).awaitAsList()
    val unread =
        download.batch.unread.associate { item ->
            val place = download.items.getValue(item.row)
            (requests[place.response] to place.path) to item.reason
        }
    val lost =
        downloadsQueries
            .itemsRead(source)
            .awaitAsList()
            .mapNotNull { unread[it.request_id to it.path] }
    return lost.firstOrNull()?.let { "${lost.size} item(s) that were read before can't be read now: $it" }
}
