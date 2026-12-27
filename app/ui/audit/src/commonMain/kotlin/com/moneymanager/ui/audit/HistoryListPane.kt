package com.moneymanager.ui.audit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.history.HistoryChoices
import com.moneymanager.presenter.history.HistoryList
import com.moneymanager.presenter.history.HistoryRow
import com.moneymanager.presenter.history.HistorySettings
import com.moneymanager.presenter.history.Pick
import com.moneymanager.presenter.history.appliedFilters
import com.moneymanager.presenter.history.causeName
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.query.CauseFilter
import com.moneymanager.ui.components.AppliedFilter
import com.moneymanager.ui.components.DateInput
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.ListPart
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.RowList
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** How many changes are read at first, and each time more are wanted. */
private const val PART = 100

/** A row of the list: a change or a fold, or, where it is null, the end of all of History. */
private data class Line(
    val row: HistoryRow?,
) {
    val key: String get() = row?.key ?: "end"
}

@Composable
internal fun PaneScope.HistoryListPane(screens: HistoryScreens) {
    val settings = screens.settings
    var older by rememberSaveable { mutableStateOf(PART) }
    var newer by rememberSaveable { mutableStateOf(0) }
    var month by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var dates by rememberSaveable { mutableStateOf(false) }
    val choices by read(screens) { screens.pages.choices() }
    val result by read(screens, settings, older, newer, month, open) {
        screens.pages.list(settings, older, month.ifEmpty { null }, newer, open.toSet())
    }

    fun filter(next: HistorySettings) {
        older = PART
        newer = 0
        screens.filter(next)
    }

    fun goTo(chosen: String) {
        month = chosen
        older = PART
        newer = 0
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = if (Theme.smallScreen) 20.dp else 36.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PageHeading("History", back = back)
        val known = (choices as? PageRead.Ready)?.value
        Filters(settings, known, ::filter, dates = { dates = !dates }, goTo = ::goTo)
        if (dates) Dates(settings, ::filter)
        ReadContent(result) { list ->
            if (list.leftOut.isNotEmpty()) Words(list.leftOut, style = Theme.type.small, color = Theme.colours.quiet)
            Changes(
                list,
                openChange = { open(ChangeRef(it)) },
                chosen = (chosen as? ChangeRef)?.change,
                showAll = { filter(HistorySettings()) },
                fold = { changes -> open = if (changes.any { it in open }) open - changes else open + changes },
                nearNewer = { if (list.newer) newer += PART },
                nearOlder = { if (list.older) older += PART },
            )
        }
    }
}

@Composable
private fun Filters(
    settings: HistorySettings,
    choices: HistoryChoices?,
    filter: (HistorySettings) -> Unit,
    dates: () -> Unit,
    goTo: (String) -> Unit,
) {
    val applied =
        choices
            ?.let { appliedFilters(settings, it) }
            .orEmpty()
            .map { [label, without] -> AppliedFilter(label) { filter(without) } }
    FilterBar(search = null, onSearch = {}, hint = "", applied = applied) {
        TickBox("Only what I did", settings.mine, { filter(settings.copy(mine = it)) })
        if (choices != null) {
            PickerButton("What", { query -> whatRows(choices, settings, query, filter) })
            PickerButton("More", { query -> moreRows(choices, settings, query, filter, dates) })
            PickerButton("Go to", { query ->
                PickerRows(
                    choices.months
                        .filter { it.second.contains(query, ignoreCase = true) }
                        .map { [month, name] -> PickerRow(name) { goTo(month) } },
                    listOf(PickerRow("The newest") { goTo("") }),
                )
            })
        }
    }
}

private fun whatRows(
    choices: HistoryChoices,
    settings: HistorySettings,
    query: String,
    filter: (HistorySettings) -> Unit,
): PickerRows {
    fun rows(
        picks: List<Pick>,
        kind: String,
        of: (Long) -> HistorySettings,
    ) = picks.filter { it.name.contains(query, ignoreCase = true) }.map { PickerRow(it.name, kind) { filter(of(it.id)) } }
    return PickerRows(
        rows(choices.accounts, "Account") { settings.copy(entity = it, category = 0) } +
            rows(choices.people, "Person") { settings.copy(entity = it, category = 0) } +
            rows(choices.assets, "Asset") { settings.copy(entity = it, category = 0) } +
            rows(choices.categories, "Category") { settings.copy(category = it, entity = 0) } +
            rows(choices.gone, "Gone") { settings.copy(entity = it, category = 0) } +
            rows(choices.goneCategories, "Category, gone") { settings.copy(category = it, entity = 0) },
    )
}

private fun moreRows(
    choices: HistoryChoices,
    settings: HistorySettings,
    query: String,
    filter: (HistorySettings) -> Unit,
    dates: () -> Unit,
): PickerRows {
    val causes =
        CauseFilter.entries.map { cause ->
            PickerRow(causeName(cause), "Cause", marked = settings.cause == cause) { filter(settings.copy(cause = cause)) }
        }
    val devices =
        choices.devices.map { PickerRow(it.name, "Device") { filter(settings.copy(device = it.id)) } }
    val sources =
        choices.sources.map { PickerRow(it.name, "Source") { filter(settings.copy(source = it.id)) } }
    return PickerRows(
        (causes + devices + sources).filter { it.text.contains(query, ignoreCase = true) },
        listOf(PickerRow("Dates") { dates() }),
    )
}

@Composable
private fun Dates(
    settings: HistorySettings,
    filter: (HistorySettings) -> Unit,
) {
    val today = remember { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    var from by rememberSaveable(settings.from) { mutableStateOf(settings.from) }
    var to by rememberSaveable(settings.to) { mutableStateOf(settings.to) }
    DateInput(from, {
        from = it
        val date = typedDate(it, today)
        if (date != null || it.isEmpty()) filter(settings.copy(from = date?.toString().orEmpty()))
    }, today, label = "From")
    DateInput(to, {
        to = it
        val date = typedDate(it, today)
        if (date != null || it.isEmpty()) filter(settings.copy(to = date?.toString().orEmpty()))
    }, today, label = "To")
}

@Composable
private fun Changes(
    list: HistoryList,
    openChange: (Long) -> Unit,
    chosen: Long?,
    showAll: () -> Unit,
    fold: (Set<Long>) -> Unit,
    nearNewer: () -> Unit,
    nearOlder: () -> Unit,
) {
    if (list.nothingYet) {
        Empty("What you add and change is listed here")
        return
    }
    if (list.rows.isEmpty()) {
        Empty("Nothing fits the filters", actions = listOf(PageAction("Show all", run = showAll)))
        return
    }
    val lines = list.rows.map(::Line) + if (list.older) emptyList() else listOf(Line(null))
    RowList(
        lines,
        key = { it.key },
        chosen = chosen?.let { "change $it" },
        onChoose = { line -> (line.row as? HistoryRow.One)?.let { openChange(it.line.change) } },
        heading = { it.row?.month.orEmpty() },
        later = if (list.older) ListPart.Loading else ListPart.Quiet,
        onNearStart = nearNewer,
        onNearEnd = nearOlder,
    ) { line ->
        when (val row = line.row) {
            null -> {
                Column(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(4.dp)) {
                    Words("This is where the database began", style = Theme.type.name)
                    Words("Settings, strategies and folders have no history", style = Theme.type.small, color = Theme.colours.quiet)
                }
            }

            is HistoryRow.Fold -> {
                ListRow(
                    (if (row.open) "▾ " else "▸ ") + row.title,
                    about = row.about,
                    onClick = { fold(row.changes) },
                )
            }

            is HistoryRow.One -> {
                ListRow(
                    row.line.title,
                    Modifier.padding(start = if (row.inside) 20.dp else 0.dp),
                    about = row.line.about,
                    chosen = chosen == row.line.change,
                    onClick = { openChange(row.line.change) },
                )
            }
        }
    }
}
