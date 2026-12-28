package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.history.ChangePage
import com.moneymanager.presenter.history.NameLine
import com.moneymanager.presenter.history.PaymentRow
import com.moneymanager.presenter.history.UndoStep
import com.moneymanager.presenter.imports.SourceRef

internal val CHANGE_KEYS =
    listOf(
        KeyBinding("Enter", "Show a list, or open what a line is about"),
        KeyBinding("u", "Undo, after showing what it will do"),
        KeyBinding("Esc", "Back"),
    )

/** How many payments of what a change made are listed at first, and how many more each time. */
private const val PART = 100

/** What of a change's page is open. */
internal class ChangeState {
    val cursor = Cursor()
    val report = Cursor()
    var unfolded by mutableStateOf(emptySet<String>())
    var made by mutableStateOf(PART)

    /** The undo that is looked at, or null. */
    var undo by mutableStateOf<UndoStep?>(null)
    var working by mutableStateOf(false)

    fun toggle(key: String) {
        unfolded = if (key in unfolded) unfolded - key else unfolded + key
    }
}

private class ChangeRead(
    val page: ChangePage,
    val made: List<PaymentRow>,
)

@Composable
internal fun ChangePlace(
    scope: PlaceScope,
    change: Long,
) {
    val state = scope.session.changePages.getOrPut(change) { ChangeState() }
    val step = state.undo
    val view = step?.view
    if (view != null) {
        ReportPage(scope, view, state.report)
        return
    }
    val pages = scope.pages
    val width = scope.width
    val madeOpen = "made" in state.unfolded
    val read =
        read(pages.ledger, change, madeOpen, state.made) {
            pages.changes.change(change)?.let { page ->
                ChangeRead(page, if (madeOpen || page.made == 1L) pages.changes.made(change, state.made) else emptyList())
            }
        }
    val value = read.value
    val lock by pages.ledger.writeLocks
        .collectAsState()

    fun MutableList<Line>.unfolding(
        key: String,
        title: String,
        count: String,
        under: MutableList<Line>.() -> Unit,
    ) {
        val open = key in state.unfolded
        add(Line(columns("${if (open) "▾" else "▸"} $title", count, width), key = key, open = { state.toggle(key) }))
        if (open) under()
    }

    fun MutableList<Line>.payments(
        section: String,
        rows: List<PaymentRow>,
    ) {
        rows.forEachIndexed { index, row ->
            val left = listOf(row.date, row.text, row.note).filter(String::isNotEmpty).joinToString(" · ")
            val id = row.transaction
            add(
                Line(
                    columns("    $left", row.amounts.joinToString("  ") { it.toString() }, width),
                    key = "$section $index",
                    open = id?.let { { scope.session.open(TransactionRef(it, change = change)) } },
                ),
            )
        }
    }

    fun MutableList<Line>.names(
        key: String,
        title: String,
        names: List<NameLine>,
        count: Int,
    ) {
        if (names.isEmpty()) return
        unfolding(key, title, "$count") {
            names.forEachIndexed { index, name ->
                // The terminal has pages of accounts only.
                val account = name.ref as? AccountRef
                add(Line("    ${name.says}", key = "$key $index", open = account?.let { { scope.session.open(it) } }))
            }
        }
    }

    val lines =
        if (value == null) {
            if (read.done && read.failure == null) listOf(note("This change is gone")) else waitingLines(read)
        } else {
            val page = value.page
            buildList {
                addAll(wrap(page.answer, width).map { Line(it) })
                add(note(page.verdict.says))
                if (page.whyNot.isNotEmpty()) addAll(wrap(page.whyNot, width).map(::note))
                page.links.forEach { link ->
                    add(Line(link.says, key = "link ${link.change}", open = { scope.session.open(ChangeRef(link.change)) }))
                }
                if (page.kinds.isNotEmpty()) add(heading("Changed: ${page.changed}"))
                for (kind in page.kinds) {
                    unfolding("kind ${kind.key}", kind.title, "${kind.rows.size}") {
                        kind.before.forEach { add(note("    $it")) }
                        payments("kind ${kind.key}", kind.rows)
                    }
                }
                if (page.gone.isNotEmpty()) unfolding("gone", "Gone", "${page.gone.size}") { payments("gone", page.gone) }
                if (page.made == 1L) {
                    add(heading("New"))
                    payments("made", value.made)
                } else if (page.made > 1) {
                    unfolding("made", "New", "${page.made}") {
                        payments("made", value.made)
                        if (value.made.size >= state.made) {
                            add(Line("    Show more", key = "made more", open = { state.made += PART }))
                        }
                    }
                }
                names("names", "Accounts and names", page.names, page.nameCount)
                names("categories", "Categories", page.categories, page.categories.size)
                if (page.sources.isNotEmpty() || page.decided.isNotEmpty()) add(heading("Why"))
                page.decided.forEach { add(Line("  $it")) }
                page.sources.forEach { source ->
                    add(
                        Line(
                            "  ${source.name.ifEmpty { "A source" }}",
                            key = "source ${source.source}",
                            open = { scope.session.open(SourceRef(source.source)) },
                        ),
                    )
                }
            }
        }

    fun undo() {
        if (state.working) return
        state.working = true
        scope.act {
            try {
                state.undo =
                    pages.changes.previewUndo(change, confirm = { scope.confirmUndo(state) }, dismiss = { state.undo = null })
                state.report.reset()
            } finally {
                state.working = false
            }
        }
    }

    val offered = value?.page?.undo
    val header =
        listOfNotNull(
            value?.let { heading(columns(it.page.title, it.page.facts.joinToString(" · "), width)) },
            offered?.let { note(if (lock == null) "u $it" else "u $it (editing is locked)") },
            step?.refused?.takeIf { it.isNotEmpty() }?.let { Line(it, color = Color.Yellow) },
            note("Working…").takeIf { state.working },
        )

    fun keys(event: KeyEvent): Boolean {
        if (event.key != "u") return false
        if (offered != null && lock == null) undo()
        return true
    }

    Page(header, lines, state.cursor, width, scope.height, ::keys)
}

/** Saves what the report over the change shows, which shows what was done, or why not. */
private fun PlaceScope.confirmUndo(state: ChangeState) {
    val save = state.undo?.save ?: return
    if (state.working) return
    state.working = true
    act {
        try {
            state.undo = save()
            state.report.reset()
        } finally {
            state.working = false
        }
    }
}
