package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.layout.onKeyEvent
import com.jakewharton.mosaic.layout.size
import com.jakewharton.mosaic.modifier.Modifier
import com.jakewharton.mosaic.ui.Box
import com.jakewharton.mosaic.ui.Column
import com.moneymanager.core.db.Ledger
import com.moneymanager.coroutines.ioDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async

/**
 * What the open database's work is a child of. The database is closed only once all of it has ended: closing under a
 * query that is still running crashes the native driver.
 */
internal val LocalDatabaseWork = staticCompositionLocalOf<CoroutineScope> { error("No database is open") }

/** Reads for a page, and again after every change of the database and of [keys]. What was read stays while it is. */
@Composable
internal fun <T> read(
    ledger: Ledger,
    vararg keys: Any?,
    block: suspend () -> T,
): Read<T> {
    val marks = remember(ledger) { ledger.marks() }
    val mark by marks.collectAsState(initial = null)
    val work = LocalDatabaseWork.current
    var result by remember { mutableStateOf(Read<T>()) }
    LaunchedEffect(ledger, mark, *keys) {
        result =
            try {
                val reading = work.async(ioDispatcher) { runCatching { block() } }
                Read(reading.await().getOrThrow(), done = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                Read(result.value, expected.message ?: expected.toString(), done = true)
            }
    }
    return result
}

/** A page: the [header] lines that stay, then the list, and the keys it takes besides moving. */
@Composable
internal fun Page(
    header: List<Line>,
    lines: List<Line>,
    cursor: Cursor,
    width: Int,
    height: Int,
    keys: (KeyEvent) -> Boolean = { false },
) {
    val rows = (height - header.size).coerceAtLeast(1)
    Box(modifier = Modifier.size(width, height).onKeyEvent { keys(it) || cursor.handle(it, lines, rows) }) {
        Column {
            Lines(header, remember { Cursor() }, width, header.size)
            Lines(lines, cursor, width, rows)
        }
    }
}
