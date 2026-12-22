package com.moneymanager.core.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.FileBatch

/**
 * Why saving [file] in place of the stored [source] would lose what rows of it already gave because they can't be read
 * now, or null when it wouldn't. A row that a rule skips is read, so removing what it gave is meant.
 *
 * [sameFile] is a reading of the same bytes, where a row is the same row. A newer version of a file has other rows, so
 * there any row that couldn't be read before counts.
 */
internal suspend fun MoneyManagerDatabase.lostRows(
    source: Long,
    file: FileBatch,
    sameFile: Boolean,
): String? {
    if (file.batch.unread.isEmpty()) return null
    val results = filesQueries.rowResults(source).awaitAsList()
    if (!sameFile) {
        val before = results.count { it.reason != null }
        return file.batch.unread.size
            .takeIf { it > before }
            ?.let { "$it row(s) of the new version can't be read: ${file.batch.unread.first().reason}" }
    }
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
    val now = file.rows.entries.associate { [row, values] -> row to filled(values) }
    val unread = file.batch.unread.associateBy { checkNotNull(now[it.row]) }
    val all = now.values.toSet()
    // Compared by what is in them, as a PDF's rows are numbered by the rules that read them.
    val lost =
        results
            .filter { it.imported }
            .map { cells[it.sheet to it.row_number].orEmpty() }
            .filter { it in unread || it !in all }
    if (lost.isEmpty()) return null
    val reason =
        lost.firstNotNullOfOrNull { unread[it]?.reason } ?: file.batch.unread
            .first()
            .reason
    return "${lost.size} row(s) that were read before can't be read now: $reason"
}

private fun filled(values: List<String>): Map<Int, String> =
    values
        .withIndex()
        .filter { it.value.isNotEmpty() }
        .associate { it.index to it.value }
