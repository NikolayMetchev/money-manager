package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.scrollbar.HorizontalScrollbarForScrollState
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.FileRows
import com.moneymanager.presenter.imports.GridColumn
import com.moneymanager.presenter.imports.RowLine
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.ticked
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.query.RowFilter
import com.moneymanager.query.RowPosition
import com.moneymanager.ui.components.AppliedFilter
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.forType
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope

/** How many values of a column are offered to tick at once. */
private const val VALUES = 50

private val NUMBER_WIDTH = 40.dp
private val LETTER_WIDTH = 7.5.dp

internal val RowFilter.title: String
    get() =
        when (this) {
            RowFilter.ALL -> "All"
            RowFilter.UNREAD -> "Unread"
            RowFilter.PAYMENT -> "Payments"
            RowFilter.WAITING -> "Not counted yet"
            RowFilter.NOTHING -> "Nothing made of them"
        }

/** How many rows or items are listed before the one that a page is opened at. */
internal const val AROUND = 5

/** Marks the row or item that the page was opened at. */
@Composable
internal fun Modifier.marked(marked: Boolean): Modifier =
    if (marked) background(Theme.colours.chosen).semantics { selected = true } else this

/** Scrolls to the item of [key] once it is listed, and puts it in the middle. It does so once. */
@Composable
internal fun ScrollToMiddle(
    list: LazyListState,
    key: Any?,
    ready: Boolean,
) {
    var done by rememberSaveable(key) { mutableStateOf(false) }
    LaunchedEffect(list, key, ready) {
        if (key == null || !ready || done) return@LaunchedEffect
        // The rows are listed a frame after they are read, and only those on the screen can be looked for.
        while (true) {
            withFrameNanos {}
            val layout = list.layoutInfo
            val found = layout.visibleItemsInfo.firstOrNull { it.key == key }
            if (found != null) {
                val height = layout.viewportEndOffset - layout.viewportStartOffset
                list.scrollToItem(found.index, -(height - found.size) / 2)
                done = true
                return@LaunchedEffect
            }
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: return@LaunchedEffect
            if (last >= layout.totalItemsCount - 1) return@LaunchedEffect
            list.scrollToItem(last)
        }
    }
}

/** The choice of what became of the rows or items to list. */
@Composable
internal fun OutcomePicker(
    filter: RowFilter,
    /** What is said for no filter. */
    all: String,
    pick: (RowFilter) -> Unit,
) {
    fun said(of: RowFilter) = if (of == RowFilter.ALL) all else of.title
    PickerButton(said(filter), { _ ->
        PickerRows(RowFilter.entries.map { PickerRow(said(it), marked = it == filter) { pick(it) } })
    })
}

private fun rowKey(position: RowPosition) = "row ${position.sheet} ${position.row}"

private val GridColumn.wide: Dp get() = LETTER_WIDTH * width + 6.dp

/** An empty value as it is said. */
private fun said(value: String) = value.ifEmpty { "(empty)" }

/**
 * The rows of a file under its columns: those that couldn't be read at first, where there are any. A column's name opens
 * the values that it can be narrowed to.
 */
@Composable
internal fun PaneScope.rowsContent(
    pages: SourcePages,
    source: Long,
    unread: Long,
    version: Any?,
    at: RowPosition?,
    list: LazyListState,
): LazyListScope.() -> Unit {
    var picked by rememberSaveable(source, at) { mutableStateOf(at?.let { RowFilter.ALL }) }
    var words by rememberSaveable(source, at) { mutableStateOf("") }
    var shown by rememberSaveable(source, at) { mutableIntStateOf(ROWS) }
    var sheet by rememberSaveable(source, at) { mutableStateOf(at?.sheet) }
    // The rows after this one are listed, so that the one opened at isn't at the end of a long read.
    var after by rememberSaveable(source, at) { mutableLongStateOf(at?.let { maxOf(it.row - AROUND - 1, -1) } ?: -1L) }
    // Each ticked value as its column, a colon and the value, which a device can keep.
    var kept by rememberSaveable(source) { mutableStateOf(emptyList<String>()) }
    var narrowing by rememberSaveable(source) { mutableStateOf<Long?>(null) }
    var find by rememberSaveable(source, narrowing) { mutableStateOf("") }
    val values = kept.groupBy({ it.substringBefore(':').toLong() }, { it.substringAfter(':') }).mapValues { it.value.toSet() }

    // A search looks at all the rows, wherever the page was opened.
    fun keep(next: Map<Long, Set<String>>) {
        after = -1
        kept = next.flatMap { [column, ticked] -> ticked.map { "$column:$it" } }
    }

    val filter = picked ?: if (unread > 0) RowFilter.UNREAD else RowFilter.ALL
    val result by readCached("sources.rows", pages, source, version, shown, filter, words, sheet, kept, after) {
        pages.fileRows(source, shown, filter, words, sheet, values, after)
    }
    val rows: FileRows? = (result as? PageRead.Ready)?.value
    val offered by readCached("sources.rowFilters", pages, source, version, rows?.sheet, narrowing, find) {
        val column = narrowing
        val shownSheet = rows?.sheet
        if (column == null || shownSheet == null) emptyList() else pages.columnValues(source, shownSheet, column, find, VALUES)
    }
    val scroll = rememberScrollState()
    val small = Theme.smallScreen
    val marked = at?.let { rowKey(it) }
    ScrollToMiddle(list, marked, ready = rows != null)
    return content@{
        item("row filters") {
            val columns = rows?.columns.orEmpty()
            FilterBar(
                words,
                {
                    words = it
                    after = -1
                },
                "Search the rows",
                applied =
                    values.map { [column, ticked] ->
                        val name = columns.firstOrNull { it.number == column }?.name ?: "Column ${column + 1}"
                        val what = ticked.singleOrNull()?.let(::said) ?: "${ticked.size} values"
                        AppliedFilter("$name: $what") { keep(values - column) }
                    },
                choices = {
                    OutcomePicker(filter, "All rows") {
                        picked = it
                        after = -1
                    }
                    if (small) {
                        PickerButton("Filter a column", { query ->
                            PickerRows(
                                columns
                                    .filter { it.name.contains(query.trim(), ignoreCase = true) }
                                    .map { column -> PickerRow(column.name) { narrowing = column.number } },
                            )
                        })
                    }
                },
            )
        }
        if (rows == null) return@content
        if (rows.sheets.size > 1) {
            item("sheets") {
                Choices(rows.sheets, rows.sheets.firstOrNull { it.sheet == rows.sheet } ?: rows.sheets.first(), {
                    sheet = it.sheet
                    after = -1
                    narrowing = null
                    kept = emptyList()
                }, { it.name })
            }
        }
        narrowing?.let { column ->
            val name =
                rows.columns
                    .firstOrNull { it.number == column }
                    ?.name
                    .orEmpty()
            item("narrow $column") {
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(2.dp)) {
                    Words("Show the rows where $name is", style = Theme.type.heading)
                    // Above the values, of which there may be many.
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        TextAction(PageAction("Any value", column in values) { keep(values - column) })
                        TextAction(PageAction("Done") { narrowing = null })
                    }
                    TextInput(find, { find = it }, "Find a value")
                    val shownValues = (offered as? PageRead.Ready)?.value.orEmpty()
                    for (value in shownValues) {
                        TickBox(said(value), value in values[column].orEmpty(), { keep(ticked(values, column, value)) })
                    }
                    if (shownValues.size >= VALUES) Words("Find a value to see others", style = Theme.type.small)
                }
                Rule()
            }
        }
        if (rows.rows.isEmpty()) item("no rows") { Words("No row is like that") }
        val pinned = rows.columns.filter { it.pinned }
        val others = rows.columns - pinned.toSet()
        if (!small && rows.rows.isNotEmpty()) {
            item("columns") { Headings(pinned, others, values.keys, scroll) { narrowing = it } }
        }
        if (after >= 0) {
            item("earlier") { TextAction(PageAction("Show earlier rows") { after = maxOf(after - ROWS, -1) }) }
        }
        items(rows.rows, key = { rowKey(it.position) }) { row ->
            val to: PageRef? = row.event ?: row.transaction?.let(::TransactionRef)
            val opens = if (to == null) Modifier else Modifier.clickable(role = Role.Button) { open(to) }
            val mark = Modifier.marked(rowKey(row.position) == marked)
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(mark)
                    .then(opens)
                    .padding(vertical = 6.dp),
                Arrangement.spacedBy(2.dp),
            ) {
                if (small) NamedCells(row, rows.columns) else Cells(row, pinned, others, scroll)
                Remark(row.became, standing = Standing.DIFFERS.takeIf { row.unread })
            }
            Rule()
        }
        if (rows.more) item("more") { TextAction(PageAction("Show more rows") { shown += ROWS }) }
    }
}

@Composable
private fun Headings(
    pinned: List<GridColumn>,
    others: List<GridColumn>,
    narrowed: Set<Long>,
    scroll: ScrollState,
    narrow: (Long) -> Unit,
) {
    @Composable
    fun heading(column: GridColumn) {
        Words(
            column.name,
            Modifier.width(column.wide.forType()).clickable(role = Role.Button) { narrow(column.number) },
            Theme.type.small.copy(textAlign = if (column.atEnd) TextAlign.End else TextAlign.Start),
            if (column.number in narrowed) Theme.colours.accent else Theme.colours.quiet,
            maxLines = 1,
        )
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(12.dp)) {
            Words("Row", Modifier.width(NUMBER_WIDTH.forType()), Theme.type.small, Theme.colours.quiet)
            pinned.forEach { heading(it) }
            Row(Modifier.weight(1f).horizontalScroll(scroll), Arrangement.spacedBy(12.dp)) {
                others.forEach { heading(it) }
            }
        }
        HorizontalScrollbarForScrollState(scroll, Modifier.fillMaxWidth())
        Rule(color = Theme.colours.ink)
    }
}

@Composable
private fun Cells(
    row: RowLine,
    pinned: List<GridColumn>,
    others: List<GridColumn>,
    scroll: ScrollState,
) {
    @Composable
    fun cell(column: GridColumn) {
        Words(
            row.cells[column.number].orEmpty(),
            Modifier.width(column.wide.forType()),
            Theme.type.body.copy(textAlign = if (column.atEnd) TextAlign.End else TextAlign.Start),
            maxLines = 1,
        )
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Words(row.number, Modifier.width(NUMBER_WIDTH.forType()), Theme.type.small, Theme.colours.quiet)
        pinned.forEach { cell(it) }
        Row(Modifier.weight(1f).horizontalScroll(scroll), Arrangement.spacedBy(12.dp)) {
            others.forEach { cell(it) }
        }
    }
}

/** A row of a file on a small screen, where columns don't fit side by side: each value with its name. */
@Composable
private fun NamedCells(
    row: RowLine,
    columns: List<GridColumn>,
) {
    Words("Row ${row.number}", style = Theme.type.small, color = Theme.colours.quiet)
    for (column in columns) {
        val value = row.cells[column.number] ?: continue
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Words(column.name, Modifier.weight(1f), Theme.type.small, Theme.colours.quiet)
            Words(value, Modifier.weight(2f))
        }
    }
}
