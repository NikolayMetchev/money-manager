package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.history.HistoryChoices
import com.moneymanager.presenter.history.HistoryList
import com.moneymanager.presenter.history.HistoryRow
import com.moneymanager.presenter.history.HistorySettings
import com.moneymanager.presenter.history.Pick
import com.moneymanager.presenter.history.appliedFilters
import com.moneymanager.presenter.history.causeName
import com.moneymanager.query.CauseFilter
import kotlinx.datetime.LocalDate

internal val HISTORY_KEYS =
    listOf(
        KeyBinding("Enter", "Open the change, or unfold alike ones"),
        KeyBinding("m", "Only what I did, or everything"),
        KeyBinding("w  c  s  d", "Only what, a cause, a source or a device"),
        KeyBinding("f  t", "From and to a day"),
        KeyBinding("g", "Go to a month"),
        KeyBinding("x", "Show all"),
    )

/** How many changes are read at first, and each time more are wanted. */
private const val PART = 100

/** Near this many lines from an end, more are read. */
private const val NEAR = 5

/** Where the person is in History. */
internal class HistoryState {
    val cursor = Cursor()
    var older by mutableStateOf(PART)
    var newer by mutableStateOf(0)

    /** The month that was gone to, or empty for the newest. */
    var month by mutableStateOf("")
    var open by mutableStateOf(emptySet<Long>())

    /** Starts from the top again, as after the filters or the month changed. */
    fun top(month: String = this.month) {
        this.month = month
        older = PART
        newer = 0
        cursor.reset()
    }
}

private class HistoryRead(
    val list: HistoryList,
    val choices: HistoryChoices,
)

/** One thing that "What" can be narrowed to. */
private data class What(
    val category: Boolean,
    val id: Long,
)

@Composable
internal fun HistoryPlace(scope: PlaceScope) {
    val state = scope.session.historyState
    val pages = scope.pages
    val width = scope.width
    val settings = pages.historySettings
    val read =
        read(pages.ledger, settings, state.older, state.newer, state.month, state.open) {
            val month = state.month.ifEmpty { null }
            HistoryRead(pages.history.list(settings, state.older, month, state.newer, state.open), pages.history.choices())
        }
    val value = read.value

    fun filter(next: HistorySettings) {
        state.top()
        pages.chooseHistory(next)
    }

    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            buildList {
                var month = ""
                for (row in value.list.rows) {
                    if (row.month != month) {
                        month = row.month
                        add(heading(month))
                    }
                    when (row) {
                        is HistoryRow.Fold -> {
                            val mark = if (row.open) "▾" else "▸"
                            add(
                                Line(
                                    columns("  $mark ${row.title}", row.about, width),
                                    key = row.key,
                                    open = { state.open = if (row.open) state.open - row.changes else state.open + row.changes },
                                ),
                            )
                        }

                        is HistoryRow.One -> {
                            val indent = if (row.inside) "      " else "  "
                            add(
                                Line(
                                    columns(indent + row.line.title, row.line.about, width),
                                    key = row.key,
                                    open = { scope.session.open(ChangeRef(row.line.change)) },
                                ),
                            )
                        }
                    }
                }
                if (value.list.nothingYet) {
                    add(note("What you add and change is listed here"))
                } else if (value.list.rows.isEmpty()) {
                    add(note("Nothing fits the filters. x shows all."))
                } else if (!value.list.older) {
                    add(note("This is where the database began. Settings, strategies and folders have no history."))
                }
            }
        }

    val choices = value?.choices
    val applied =
        listOfNotNull("Only what I did".takeIf { settings.mine }) +
            choices?.let { known -> appliedFilters(settings, known).map { it.first } }.orEmpty()
    val header =
        listOfNotNull(
            heading(columns("History", applied.joinToString(" · "), width)),
            value
                ?.list
                ?.leftOut
                ?.takeIf { it.isNotEmpty() }
                ?.let(::note),
        )

    fun keys(event: KeyEvent): Boolean {
        when (event.key) {
            "m" -> filter(settings.copy(mine = !settings.mine))
            "x" -> filter(HistorySettings())
            "w" -> choices?.let { scope.pickWhat(it, settings, ::filter) }
            "c" -> scope.pickCause(settings, ::filter)
            "s" -> choices?.let { scope.pickOne("Source", it.sources, settings.source) { id -> filter(settings.copy(source = id)) } }
            "d" -> choices?.let { scope.pickOne("Device", it.devices, settings.device) { id -> filter(settings.copy(device = id)) } }
            "f" -> scope.askDay("From", settings.from) { filter(settings.copy(from = it)) }
            "t" -> scope.askDay("To", settings.to) { filter(settings.copy(to = it)) }
            "g" -> choices?.let { scope.pickMonth(it) { month -> state.top(month) } }
            else -> return false
        }
        return true
    }

    // Reads more as the chosen line comes near an end of what was read.
    if (value != null) {
        if (value.list.older && state.cursor.nearness(lines, fromStart = false) < NEAR) state.older += PART
        if (value.list.newer && state.cursor.nearness(lines, fromStart = true) < NEAR) state.newer += PART
    }

    Page(header, lines, state.cursor, width, scope.height, ::keys)
}

private fun PlaceScope.pickWhat(
    choices: HistoryChoices,
    settings: HistorySettings,
    filter: (HistorySettings) -> Unit,
) {
    fun items(
        picks: List<Pick>,
        kind: String,
        category: Boolean = false,
    ) = picks.map { What(category, it.id) to "${it.name} ($kind)" }
    val items =
        items(choices.accounts, "account") + items(choices.people, "person") + items(choices.assets, "asset") +
            items(choices.categories, "category", category = true) + items(choices.gone, "gone") +
            items(choices.goneCategories, "category, gone", category = true)
    val chosen =
        setOfNotNull(
            settings.entity.takeIf { it != 0L }?.let { What(false, it) },
            settings.category.takeIf { it != 0L }?.let { What(true, it) },
        )
    session.pick("Only what altered", items, chosen, single = true) { picked ->
        val what = picked.singleOrNull()
        filter(
            settings.copy(
                entity = what?.takeUnless { it.category }?.id ?: 0,
                category = what?.takeIf { it.category }?.id ?: 0,
            ),
        )
    }
}

private fun PlaceScope.pickCause(
    settings: HistorySettings,
    filter: (HistorySettings) -> Unit,
) {
    session.pick(
        "Cause",
        CauseFilter.entries.map { it to causeName(it) },
        setOfNotNull(settings.cause),
        single = true,
    ) { filter(settings.copy(cause = it.singleOrNull())) }
}

/** Chooses one of [picks], or none. */
private fun PlaceScope.pickOne(
    title: String,
    picks: List<Pick>,
    chosen: Long,
    apply: (Long) -> Unit,
) {
    session.pick(title, picks.map { it.id to it.name }, setOfNotNull(chosen.takeIf { it != 0L }), single = true) {
        apply(it.singleOrNull() ?: 0)
    }
}

private fun PlaceScope.pickMonth(
    choices: HistoryChoices,
    apply: (String) -> Unit,
) {
    session.pick("Go to", listOf("" to "The newest") + choices.months, emptySet(), single = true) {
        apply(it.singleOrNull().orEmpty())
    }
}

private fun PlaceScope.askDay(
    label: String,
    day: String,
    apply: (String) -> Unit,
) = askDate(label, day.takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) }) { apply(it?.toString().orEmpty()) }
