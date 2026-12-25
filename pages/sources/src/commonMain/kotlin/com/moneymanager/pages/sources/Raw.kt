package com.moneymanager.pages.sources

import com.moneymanager.core.queries.RowPosition
import com.moneymanager.core.strategy.OpenedFile
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import kotlinx.coroutines.withContext

/** The rows of a table that nothing has read, as the file has them. None for another kind of file. */
internal suspend fun rawRows(
    name: String,
    bytes: ByteArray,
    limit: Int,
    words: String,
): List<RowLine> =
    runCatchingCancellable {
        withContext(ioDispatcher) {
            OpenedFile(SourceFile(name, bytes))
                .sheets()
                .asSequence()
                .flatMap { sheet ->
                    sheet.rows.asSequence().mapIndexed { index, values -> Triple(sheet.sheet, index, values) }
                }.filter { [_, _, values] -> values.any { it.isNotBlank() } }
                .filter { [_, _, values] -> words.isBlank() || values.any { it.contains(words.trim(), ignoreCase = true) } }
                .take(limit)
                .map { [sheet, index, values] ->
                    RowLine(
                        RowPosition(sheet.toLong(), index.toLong()),
                        "${index + 1}",
                        values.mapIndexed { column, value -> "Column ${column + 1}" to value },
                        "Not read",
                        transaction = null,
                        unread = false,
                    )
                }.toList()
        }
    }.getOrDefault(emptyList())
