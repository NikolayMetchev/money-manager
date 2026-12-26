package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.sources.ReportSection
import com.moneymanager.pages.sources.ReportView

/** Chooses one of [actions], and does it. */
private fun PlaceScope.choose(
    title: String,
    actions: List<PageAction>,
) {
    val offered = actions.filter { it.enabled }
    if (offered.isEmpty()) return
    session.pick(title, offered.indices.map { it to offered[it].label }, emptySet(), single = true) { picked ->
        picked.singleOrNull()?.let { offered[it].run() }
    }
}

/** A report: of what adding, removing or undoing will do, or of what it did. It is confirmed as a whole. */
@Composable
internal fun ReportPage(
    scope: PlaceScope,
    view: ReportView,
    cursor: Cursor,
) {
    val width = scope.width
    var unfolded by remember(view.title) { mutableStateOf(emptySet<String>()) }

    fun section(section: ReportSection): List<Line> {
        val open = section.standsOut || section.key in unfolded
        val toggle: (() -> Unit)? =
            if (section.standsOut) {
                null
            } else {
                { unfolded = if (section.key in unfolded) unfolded - section.key else unfolded + section.key }
            }
        val mark = if (open) "▾" else "▸"
        val title = Line("$mark ${section.title}", key = "section ${section.key}", open = toggle)
        if (!open) return listOf(title)
        return listOf(title) +
            section.rows.mapIndexed { index, row ->
                val left = listOf(row.date, row.text, row.about).filter(String::isNotEmpty).joinToString(" · ")
                val right = (row.amounts.map { it.toString() } + listOfNotNull(row.note.ifEmpty { null })).joinToString("  ")
                val choices = row.actions.joinToString("") { " [${it.label}]" }
                Line(
                    columns("  $left$choices", right, width),
                    key = "${section.key} $index",
                    open = { scope.choose(row.text, row.actions) },
                )
            }
    }

    val lines =
        buildList {
            addAll(wrap(view.verdict, width).map { Line(it, color = if (view.needs) Color.Yellow else Color.Unspecified) })
            view.questions.forEachIndexed { index, question ->
                add(heading(question.title))
                if (question.about.isNotEmpty()) add(note("  ${question.about}"))
                add(
                    Line(
                        "  " + question.answers.joinToString("") { "[${it.label}] " },
                        key = "question $index",
                        open = { scope.choose(question.title, question.answers) },
                    ),
                )
            }
            view.balances.forEach {
                add(
                    Line(
                        columns("${it.account}  ${it.says}", it.amount.toString(), width),
                        color = if (it.differs) Color.Red else Color.Unspecified,
                    ),
                )
            }
            view.sections.forEach { addAll(section(it)) }
        }
    val offers =
        listOfNotNull(
            view.confirm?.let { "y ${it.label}" },
            view.undo?.let { "z ${it.label}" },
            "Esc ${view.dismiss.label}",
        ).joinToString(" · ")
    val header = listOf(heading(columns(view.title, view.subtitle, width)), note(offers))

    fun keys(event: KeyEvent): Boolean {
        val action =
            when (event.key) {
                "y" -> view.confirm
                "z" -> view.undo
                "Escape" -> view.dismiss
                else -> return false
            }
        action?.takeIf { it.enabled }?.run?.invoke()
        return true
    }

    Page(header, lines, cursor, width, scope.height, ::keys)
}
