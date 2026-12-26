package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.ui.Color
import com.jakewharton.mosaic.ui.Column
import com.jakewharton.mosaic.ui.Text
import com.jakewharton.mosaic.ui.TextStyle
import com.moneymanager.terminal.fit

/**
 * One line of a page. A line with a [key] can be chosen, and Enter does [open]; the others are only read. Every page of
 * the terminal is a list of these, so that they all move and scroll alike.
 */
internal data class Line(
    val text: String,
    val key: Any? = null,
    val style: TextStyle = TextStyle.Unspecified,
    val color: Color = Color.Unspecified,
    val open: (() -> Unit)? = null,
)

internal fun heading(text: String) = Line(text, style = TextStyle.Bold)

internal fun note(text: String) = Line(text, style = TextStyle.Dim)

/** Where a page's list is: the chosen line, told by its key so that it stays chosen when the lines change under it. */
internal class Cursor {
    private var key by mutableStateOf<Any?>(null)
    private var index by mutableIntStateOf(0)

    // How far down the window the chosen line is, so that it stays there when lines are read above it.
    private var down by mutableIntStateOf(0)

    // Where a list that nothing can be chosen in is scrolled to.
    private var top by mutableIntStateOf(0)

    private fun choosable(lines: List<Line>): List<Int> = lines.indices.filter { lines[it].key != null }

    /** The chosen place among the choosable lines. */
    private fun at(
        lines: List<Line>,
        choosable: List<Int>,
    ): Int {
        val follows = choosable.indexOfFirst { lines[it].key == key }
        return if (follows >= 0) follows else index.coerceIn(0, (choosable.size - 1).coerceAtLeast(0))
    }

    /** The line that is chosen, or -1 if none can be. */
    fun chosen(lines: List<Line>): Int {
        val choosable = choosable(lines)
        return choosable.getOrNull(at(lines, choosable)) ?: -1
    }

    /** The first line to draw of [lines] in a window of [rows]. */
    fun first(
        lines: List<Line>,
        rows: Int,
    ): Int {
        val line = chosen(lines)
        // A list that nothing can be chosen in is scrolled itself.
        if (line < 0) return top.coerceIn(0, (lines.size - rows).coerceAtLeast(0))
        // What stands above the first choosable line, such as its heading, is shown with it.
        if (line < rows && choosable(lines).firstOrNull() == line) return 0
        // A list that got shorter leaves no room empty below it while lines are hidden above.
        return (line - down.coerceIn(0, (rows - 1).coerceAtLeast(0))).coerceIn(0, (lines.size - rows).coerceAtLeast(0))
    }

    /** How near the end (or with [fromStart] the start) the chosen line is, in choosable lines. */
    fun nearness(
        lines: List<Line>,
        fromStart: Boolean,
    ): Int {
        val choosable = choosable(lines)
        val at = at(lines, choosable)
        return if (fromStart) at else choosable.size - 1 - at
    }

    /** Chooses [wanted] and brings it to the top, under what stands just above it, such as its month. */
    fun choose(
        lines: List<Line>,
        wanted: Any,
    ) {
        key = wanted
        index = choosable(lines).indexOfFirst { lines[it].key == wanted }.coerceAtLeast(0)
        down = 1
    }

    fun reset() {
        key = null
        index = 0
        down = 0
        top = 0
    }

    /** Moves or opens by [event], in a window of [rows]; false for a key that isn't the list's. */
    fun handle(
        event: KeyEvent,
        lines: List<Line>,
        rows: Int,
    ): Boolean {
        val choosable = choosable(lines)
        val at = at(lines, choosable)
        val step =
            when (event.key) {
                "ArrowUp" -> {
                    -1
                }

                "ArrowDown" -> {
                    1
                }

                "PageUp" -> {
                    -rows
                }

                "PageDown" -> {
                    rows
                }

                "Home" -> {
                    -lines.size
                }

                "End" -> {
                    lines.size
                }

                "Enter" -> {
                    lines.getOrNull(chosen(lines))?.open?.invoke()
                    return true
                }

                else -> {
                    return false
                }
            }
        if (choosable.isEmpty()) {
            top = (first(lines, rows) + step).coerceIn(0, (lines.size - rows).coerceAtLeast(0))
            return true
        }
        val shownFrom = first(lines, rows)
        val next = (at + step).coerceIn(0, choosable.size - 1)
        index = next
        key = lines[choosable[next]].key
        val line = choosable[next]
        down = (line - shownFrom).coerceIn(0, (rows - 1).coerceAtLeast(0))
        return true
    }
}

/** [lines] in a window of [rows], with the chosen one marked. */
@Composable
internal fun Lines(
    lines: List<Line>,
    cursor: Cursor,
    width: Int,
    rows: Int,
) {
    val first = cursor.first(lines, rows)
    val chosen = cursor.chosen(lines)
    Column {
        lines.drop(first).take(rows.coerceAtLeast(0)).forEachIndexed { offset, line ->
            Text(
                fit(line.text, width),
                textStyle = if (first + offset == chosen) TextStyle.Invert else line.style,
                color = line.color,
            )
        }
    }
}

/** A key and what it does, as the help overlay lists it. */
internal data class KeyBinding(
    val keys: String,
    val description: String,
)
