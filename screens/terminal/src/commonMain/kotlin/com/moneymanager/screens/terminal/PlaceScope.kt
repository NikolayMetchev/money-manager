package com.moneymanager.screens.terminal

import com.jakewharton.mosaic.ui.Color
import com.moneymanager.terminal.fit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** What a page of the terminal can use. */
internal class PlaceScope(
    val session: Session,
    val pages: Pages,
    val prompter: DialogPrompter,
    val width: Int,
    val height: Int,
    private val coroutines: CoroutineScope,
    /** Nothing that writes is offered while the database is locked. */
    val locked: Boolean,
) {
    /** Does [block], which may ask the person something. What goes wrong is told in the footer. */
    fun act(block: suspend () -> Unit) {
        coroutines.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                prompter.error(expected.message ?: expected.toString())
            }
        }
    }

    /** Asks for a line of text; [apply] gets what was typed, or [initial] unchanged for an empty answer. */
    fun ask(
        label: String,
        initial: String = "",
        apply: suspend (String) -> Unit,
    ) = act { prompter.text(label, initial)?.let { apply(it) } }

    /** Asks for a date as YYYY-MM-DD. An answer of `-` takes the date away. */
    fun askDate(
        label: String,
        initial: LocalDate?,
        apply: suspend (LocalDate?) -> Unit,
    ) = ask("$label (YYYY-MM-DD, - for none)", initial?.toString().orEmpty()) { typed ->
        if (typed == "-" || typed.isEmpty()) {
            apply(null)
        } else {
            val date = requireNotNull(runCatching { LocalDate.parse(typed) }.getOrNull()) { "'$typed' isn't a date (YYYY-MM-DD)" }
            apply(date)
        }
    }
}

/** [left] and [right] on one line of [width], with [right] against the edge. The left is cut first. */
internal fun columns(
    left: String,
    right: String,
    width: Int,
): String {
    if (right.isEmpty()) return fit(left, width)
    val room = (width - right.length - 1).coerceAtLeast(0)
    return fit(left, room).padEnd(room) + " " + right
}

/** What a page says while nothing was read, or what was wrong. */
internal fun waitingLines(read: Read<*>): List<Line> =
    listOfNotNull(
        read.failure?.let { Line(it, color = Color.Red) },
        note("Reading…").takeIf { !read.done },
    )

/** What was read for a page: nothing yet, or [value], or why it couldn't be read. */
internal class Read<T>(
    val value: T? = null,
    val failure: String? = null,
    val done: Boolean = false,
)
