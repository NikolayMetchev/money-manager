package com.moneymanager.screens.why

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.core.queries.RowAt
import com.moneymanager.core.queries.RowPosition
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.why.SourcePlace
import com.moneymanager.pages.why.SourcePlaceRef
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** "Where it says so": the source itself, open at the place, with what was used marked. */
@Composable
internal fun PaneScope.SourcePage(
    pages: WhyPages,
    ref: SourcePlaceRef,
) {
    val result by read(pages, ref) { pages.place(ref.leg, ref.line) }
    ReadContent(result) { place ->
        when {
            place == null -> DetailPage("This place is gone", back = back)
            place.rows.isNotEmpty() -> Rows(pages, place)
            else -> DetailPage(place.source, facts = listOf(place.at), back = back) { itemsOrTyped(place) }
        }
    }
}

@Composable
private fun PaneScope.Rows(
    pages: WhyPages,
    place: SourcePlace,
) {
    var at by remember(place) { mutableStateOf(place.rows.first()) }
    val result by read(pages, place.sourceId, at) { pages.row(place.sourceId, at) }
    ReadContent(result) { found ->
        DetailPage(place.source, facts = listOf(place.at), back = back) {
            if (found == null) return@DetailPage
            item("where") { Where(found, place.rows, at) { at = it } }
            row(found, place.used[at].orEmpty())
            item("became") { Became(found) { open(TransactionRef(it)) } }
        }
    }
}

/** Which row this is, the way to its neighbours, and to the next row that the record takes. */
@Composable
private fun Where(
    found: RowAt,
    taken: List<RowPosition>,
    at: RowPosition,
    goTo: (RowPosition) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(14.dp)) {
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
) {
    if (found.row.error.isNotEmpty()) item("error") { Words("It couldn't be read: ${found.row.error}") }
    val cells = found.row.cells
    items(cells.size) { index ->
        val cell = cells[index]
        Named(cell.name.ifEmpty { "Column ${cell.column + 1}" }, cell.value, cell.column in used)
    }
    item("marked") {
        val says = if (used.isEmpty()) "Nothing here was used: set by the strategy" else "Marked: was used for this amount"
        Words(says, Modifier.padding(vertical = 8.dp), Theme.type.small, Theme.colours.quiet)
    }
}

private fun LazyListScope.itemsOrTyped(place: SourcePlace) {
    if (place.typed.isNotEmpty()) item("typed") { Words("Typed: ${place.typed}") }
    for (item in place.items) {
        item("url ${item.url}") { Words("GET ${item.url}", style = Theme.type.small, color = Theme.colours.quiet) }
        items(item.fields.size) { index -> item.fields[index].let { Named(it.name, it.value, it.used) } }
    }
}

/** A name and its value. A marked one has a bar beside it, and says so to a screen reader. */
@Composable
private fun Named(
    name: String,
    value: String,
    marked: Boolean,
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
            Words(name, Modifier.weight(0.4f).padding(vertical = 4.dp), Theme.type.small, Theme.colours.quiet)
            Words(value, Modifier.weight(0.6f).padding(vertical = 4.dp), if (marked) Theme.type.name else Theme.type.body)
        }
        Rule()
    }
}

@Composable
private fun Became(
    found: RowAt,
    open: (Long) -> Unit,
) {
    Column(Modifier.padding(top = 8.dp)) {
        Words("What it became", style = Theme.type.heading)
        if (found.row.outcomes.isEmpty()) Words("The strategy left it out")
        for (outcome in found.row.outcomes.distinctBy { it.transaction to it.setAside }) {
            val transaction = outcome.transaction
            if (transaction != null) {
                TextAction(PageAction("A payment") { open(transaction) })
            } else {
                Words("It isn't counted yet: ${outcome.setAside.orEmpty()}")
            }
        }
    }
}
