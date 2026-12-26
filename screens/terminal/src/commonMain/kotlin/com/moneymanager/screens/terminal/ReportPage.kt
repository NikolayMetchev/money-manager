package com.moneymanager.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.sources.MERGE_LABEL
import com.moneymanager.pages.sources.ReportSection
import com.moneymanager.pages.sources.ReportView
import com.moneymanager.pages.sources.SourceRef

/** What writes can't be chosen while the database is locked, which the footer says. */
private fun PageAction.choosable(locked: Boolean): Boolean = enabled && !(writes && locked)

/** Chooses one of [actions], and does it. */
private fun PlaceScope.choose(
    title: String,
    actions: List<PageAction>,
    locked: Boolean,
) {
    val offered = actions.filter { it.choosable(locked) }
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
    val lock by scope.pages.ledger.writeLocks
        .collectAsState()
    val locked = lock != null
    val confirm = view.confirm?.takeIf { it.choosable(locked) }
    val undo = view.undo?.takeIf { it.choosable(locked) }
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
                val offered = row.actions + row.choices.map { it.copy(label = "It is ${it.label}") }
                val choices = row.actions.joinToString("") { " [${it.label}]" } + if (row.choices.isEmpty()) "" else " [$MERGE_LABEL]"
                Line(
                    columns("  $left$choices", right, width),
                    key = "${section.key} $index",
                    open = { scope.choose(row.text, offered, locked) },
                )
            }
    }

    val lines =
        buildList {
            addAll(wrap(view.verdict, width).map { Line(it, color = if (view.needs) Color.Yellow else Color.Unspecified) })
            view.questions.forEachIndexed { index, question ->
                val answers =
                    question.answers +
                        listOfNotNull(
                            question.source?.let { source -> PageAction("Its page") { scope.session.open(SourceRef(source)) } },
                        )
                add(heading(question.title))
                if (question.about.isNotEmpty()) add(note("  ${question.about}"))
                add(
                    Line(
                        "  " + answers.joinToString("") { "[${it.label}] " },
                        key = "question $index",
                        open = { scope.choose(question.title, answers, locked) },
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
            confirm?.let { "y ${it.label}" },
            undo?.let { "z ${it.label}" },
            "Esc ${view.dismiss.label}",
        ).joinToString(" · ")
    val header = listOf(heading(columns(view.title, view.subtitle, width)), note(offers))

    fun keys(event: KeyEvent): Boolean {
        val action =
            when (event.key) {
                "y" -> confirm
                "z" -> undo
                "Escape" -> view.dismiss
                else -> return false
            }
        action?.takeIf { it.enabled }?.run?.invoke()
        return true
    }

    Page(header, lines, cursor, width, scope.height, ::keys)
}
