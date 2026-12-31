package com.moneymanager.ui.screens.why

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.importdirectory.LeftOut
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.imports.SourceRequestRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.why.SourcePlace
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.query.ItemAt
import com.moneymanager.query.RowAt
import com.moneymanager.query.RowPosition
import com.moneymanager.query.SourceRowEntry
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.forType
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** How many rows are shown before and after the one that was opened, and how many more each time. */
private const val ROWS_AROUND = 5
private const val ROWS_MORE = 50

/** How much of the width a name takes beside its value. */
private const val NAME_SHARE = 0.4f

/** "Where it says so": the source itself, open at the place, with what was used marked. */
@Composable
internal fun PaneScope.SourcePage(
    pages: WhyPages,
    ref: PageRef,
    find: suspend () -> SourcePlace?,
) {
    val result by readCached("why.find", pages, ref) { find() }
    ReadContent(result) { place ->
        when {
            place == null -> DetailPage("This place is gone", back = back)
            place.rows.isNotEmpty() -> Rows(pages, place)
            else -> Items(pages, place)
        }
    }
}

@Composable
private fun PaneScope.Rows(
    pages: WhyPages,
    place: SourcePlace,
) {
    var at by remember(place) { mutableStateOf(place.rows.first()) }
    var before by remember(at) { mutableIntStateOf(ROWS_AROUND) }
    var after by remember(at) { mutableIntStateOf(ROWS_AROUND) }
    val used = place.used[at].orEmpty()
    val result by readCached("why.row", pages, place.sourceId, at) { pages.row(place.sourceId, at) }
    val around by readCached("why.around", pages, place.sourceId, at, before, after) { pages.around(place.sourceId, at, before, after) }
    ReadContent(result) { found ->
        // Only a row that nothing was made of needs the source to be read again, which says which rule left it out.
        val leftOut = if (found?.fate?.nothing == true) leftOutOfRow(pages, place.sourceId, at) else null
        val picture = pdfPicture(pages, place.sourceId, at, used)
        DetailPage(place.source, facts = listOf(place.at), back = back) {
            if (found == null) return@DetailPage
            item("where") { Where(found, place.rows, at) { at = it } }
            picture?.let { pdfPage(it) }
            row(found, used, place.usedFor)
            item("became") { Became(found.fate, leftOut, leads(place.sourceId, place.strategy)) }
            val rows = (around as? PageRead.Ready)?.value
            if (rows != null) rowsAround(rows, at, before, after, { before += ROWS_MORE }, { after += ROWS_MORE }) { at = it }
        }
    }
}

@Composable
private fun PaneScope.leftOutOfRow(
    pages: WhyPages,
    source: Long,
    at: RowPosition,
): LeftOut? {
    val result by readCached("why.leftOutRow", pages, source, at) {
        pages.leftOut(source)?.rows?.get(SourceRow(at.sheet.toInt(), at.row.toInt()))
    }
    return (result as? PageRead.Ready)?.value
}

/** Which row this is, the way to its neighbours, and to the next row that the record takes. */
@Composable
private fun Where(
    found: RowAt,
    taken: List<RowPosition>,
    at: RowPosition,
    goTo: (RowPosition) -> Unit,
) {
    FlowRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(14.dp)) {
        Words("Row ${found.row.row + 1} of ${found.count}", Modifier.weight(1f), Theme.type.heading)
        TextAction(PageAction("Previous row", found.previous != null) { found.previous?.let(goTo) })
        TextAction(PageAction("Next row", found.next != null) { found.next?.let(goTo) })
        if (taken.size > 1) {
            TextAction(PageAction("Next used") { goTo(taken[(taken.indexOf(at) + 1) % taken.size]) })
        }
    }
}

private fun LazyListScope.row(
    found: RowAt,
    used: Set<Long>,
    usedFor: String,
) {
    val cells = found.row.cells
    items(cells.size) { index ->
        val cell = cells[index]
        Named(cell.name.ifEmpty { "Column ${cell.column + 1}" }, cell.value, cell.column in used)
    }
    if (usedFor.isNotEmpty()) {
        item("marked") {
            val says = if (used.isEmpty()) "Nothing here was used: set by the strategy" else "Marked: was used for $usedFor"
            Words(says, Modifier.padding(vertical = 8.dp), Theme.type.small, Theme.colours.quiet)
        }
    }
}

/** The rows near this one, so that a long file is read in parts. */
private fun LazyListScope.rowsAround(
    rows: List<SourceRowEntry>,
    at: RowPosition,
    before: Int,
    after: Int,
    earlier: () -> Unit,
    more: () -> Unit,
    goTo: (RowPosition) -> Unit,
) {
    val index = rows.indexOfFirst { it.sheet == at.sheet && it.row == at.row }
    if (rows.size < 2 || index < 0) return
    item("around") {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(14.dp)) {
            Words("Rows around it", Modifier.weight(1f), Theme.type.heading)
            if (index >= before) TextAction(PageAction("Earlier rows") { earlier() })
        }
    }
    items(rows.size) { position ->
        val entry = rows[position]
        ListRow(
            "Row ${entry.row + 1}",
            about = entry.cells.filter { it.isNotBlank() }.joinToString(" · "),
            chosen = position == index,
            onClick = { goTo(RowPosition(entry.sheet, entry.row)) },
        )
    }
    if (rows.size - index - 1 >= after) item("after") { TextAction(PageAction("More rows") { more() }) }
}

@Composable
private fun PaneScope.Items(
    pages: WhyPages,
    place: SourcePlace,
) {
    val own = place.items.singleOrNull()
    // An item is walked through only where the line was read from just one.
    var path by remember(place) { mutableStateOf(own?.path.orEmpty()) }
    val moved = own != null && path != own.path
    val result by readCached("why.item", pages, place, path) { own?.let { if (moved) pages.item(it.request, path) else it } }
    val shown = (result as? PageRead.Ready)?.value
    val items = if (own == null) place.items else listOfNotNull(shown)
    val leftOut = items.singleOrNull()?.takeIf { it.fate.nothing }?.let { leftOutOfItem(pages, place.sourceId, it) }
    DetailPage(place.source, facts = listOf(place.at), back = back) {
        if (place.typed.isNotEmpty()) item("typed") { Words("Typed: ${place.typed}") }
        items.forEachIndexed { number, item ->
            item("where $number") {
                Item(item) { path = it }
                TextAction(
                    PageAction("Open API request and response") {
                        open(SourceRequestRef(place.sourceId, item.request, item.path))
                    },
                )
            }
            items(item.fields.size) { index -> item.fields[index].let { Named(it.name, it.value, it.used) } }
            item("became $number") { Became(item.fate, leftOut, leads(place.sourceId, place.strategy)) }
        }
    }
}

@Composable
private fun PaneScope.leftOutOfItem(
    pages: WhyPages,
    source: Long,
    item: ItemAt,
): LeftOut? {
    val result by readCached("why.leftOutItem", pages, source, item.request, item.path) {
        pages.leftOut(source)?.items?.get(item.request to item.path)
    }
    return (result as? PageRead.Ready)?.value
}

/** Which item of its list this is, the way to its neighbours, and the request that was answered with it. */
@Composable
private fun Item(
    item: ItemAt,
    goTo: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        if (item.count > 1) {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
                Words("Item ${item.number} of ${item.count}", Modifier.weight(1f), Theme.type.heading)
                TextAction(PageAction("Previous item", item.previous != null) { item.previous?.let(goTo) })
                TextAction(PageAction("Next item", item.next != null) { item.next?.let(goTo) })
            }
        }
        Words(item.url, style = Theme.type.small, color = Theme.colours.quiet)
    }
}

/** A name and its value. A marked one has a bar beside it, and says so to a screen reader. */
@Composable
fun Named(
    name: String,
    value: String,
    marked: Boolean,
    /** A number needs no more room than itself. */
    narrow: Boolean = false,
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .semantics(mergeDescendants = true) { if (marked) contentDescription = "Used" },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(if (marked) Theme.colours.accent else Color.Transparent))
            val named = if (narrow) Modifier.width(32.dp.forType()) else Modifier.weight(NAME_SHARE)
            Words(name, named.padding(vertical = 4.dp), Theme.type.small, Theme.colours.quiet)
            Words(value, Modifier.weight(1f - NAME_SHARE).padding(vertical = 4.dp), if (marked) Theme.type.name else Theme.type.body)
        }
        Rule()
    }
}
