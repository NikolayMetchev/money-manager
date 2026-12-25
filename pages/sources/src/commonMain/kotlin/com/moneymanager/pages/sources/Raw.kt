package com.moneymanager.pages.sources

import com.moneymanager.core.queries.RowPosition
import com.moneymanager.core.strategy.OpenedFile
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import kotlinx.coroutines.withContext

/** The sheets of a table that nothing has read, as the file has them. None for another kind of file. */
internal suspend fun rawSheets(
    name: String,
    bytes: ByteArray,
): List<Pair<SheetTab, List<RowLine>>> =
    runCatchingCancellable {
        withContext(ioDispatcher) {
            OpenedFile(SourceFile(name, bytes)).sheets().map { sheet ->
                val number = sheet.sheet.toLong()
                SheetTab(number, sheet.sheetName ?: name) to
                    sheet.rows.mapIndexedNotNull { index, values ->
                        if (values.all { it.isBlank() }) return@mapIndexedNotNull null
                        RowLine(
                            RowPosition(number, index.toLong()),
                            "${index + 1}",
                            values.mapIndexed { column, value -> "Column ${column + 1}" to value },
                            "Not read",
                            transaction = null,
                            unread = false,
                            cells = values.withIndex().filter { it.value.isNotEmpty() }.associate { it.index.toLong() to it.value },
                        )
                    }
            }
        }
    }.getOrDefault(emptyList())

/** Whether [row] is as narrowed: it holds [words] in a cell, and each narrowed column one of its ticked values. */
internal fun RowLine.holds(
    words: String,
    values: Map<Long, Set<String>>,
): Boolean =
    (words.isBlank() || cells.values.any { it.contains(words.trim(), ignoreCase = true) }) &&
        values.all { [column, ticked] -> ticked.isEmpty() || cells[column].orEmpty() in ticked }
