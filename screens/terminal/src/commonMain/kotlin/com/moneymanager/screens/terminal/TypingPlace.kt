package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.layout.KeyEvent

/**
 * The text of a PDF, line by line, to type what couldn't be read. A page that is changed is typed; the others stay as
 * they were read.
 */
@Composable
internal fun TypingPlace(
    scope: PlaceScope,
    source: Long,
) {
    val runs = scope.pages.runs
    val state = scope.session.sourcesState
    val read = read(scope.pages.ledger, source) { scope.pages.sources.typing(source, runs.typedDraft(source)) }
    val typing = read.value
    var edited by remember(source) { mutableStateOf(emptyMap<Int, List<String>>()) }
    var page by remember(source) { mutableIntStateOf(0) }
    val cursor = remember(source) { Cursor() }

    fun linesOf(at: Int) = edited[at] ?: typing?.pages?.getOrNull(at).orEmpty()

    fun change(to: List<String>) {
        edited = edited + (page to to)
    }

    val text = linesOf(page)
    val lines =
        if (typing == null) {
            waitingLines(read)
        } else {
            text.mapIndexed { index, line ->
                Line(
                    "${index + 1}".padStart(NUMBER_WIDTH) + "  $line",
                    key = index,
                    open = {
                        scope.ask("Line ${index + 1}", line) { typed -> change(linesOf(page).toMutableList().also { it[index] = typed }) }
                    },
                )
            }
        }
    val header =
        listOf(
            heading("Type what ${typing?.name.orEmpty()} says"),
            note("Page ${page + 1} of ${typing?.pages?.size ?: 1} · Enter change · + add · - delete · n, p page"),
            note(if (scope.locked) "Esc back (editing is locked)" else "y read it · u read the pages by themselves again · Esc back"),
        )

    fun keys(event: KeyEvent): Boolean {
        val current = typing ?: return false
        val chosen = lines.getOrNull(cursor.chosen(lines))?.key as? Int
        if (scope.locked && event.key in setOf("y", "u")) return true
        when (event.key) {
            "+" -> {
                scope.ask("The new line") { typed ->
                    change(linesOf(page).toMutableList().also { it.add((chosen?.plus(1) ?: it.size).coerceAtMost(it.size), typed) })
                }
            }

            "-" -> {
                if (chosen != null) change(text.filterIndexed { index, _ -> index != chosen })
            }

            "n" -> {
                page = (page + 1).coerceAtMost(current.pages.size - 1)
            }

            "p" -> {
                page = (page - 1).coerceAtLeast(0)
            }

            "y" -> {
                val typed = (current.typed + edited.filter { [at, to] -> to != current.pages.getOrNull(at) }.keys)
                runs.type(source, typed.associateWith { linesOf(it) })
                state.typing = null
                scope.session.goTo(scope.session.place)
            }

            "u" -> {
                runs.type(source, emptyMap())
                state.typing = null
                scope.session.goTo(scope.session.place)
            }

            "Escape" -> {
                state.typing = null
            }

            else -> {
                return false
            }
        }
        return true
    }

    Page(header, lines, cursor, scope.width, scope.height, ::keys)
}

private const val NUMBER_WIDTH = 4
