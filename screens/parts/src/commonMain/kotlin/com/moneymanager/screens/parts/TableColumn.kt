package com.moneymanager.screens.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * A named column. [weight] is its share of the width, [atEnd] puts what is in it at its right, as figures are, and
 * [cell] draws one row's.
 */
class TableColumn<T>(
    val title: String,
    val weight: Float = 1f,
    val atEnd: Boolean = false,
    val cell: @Composable (T) -> Unit,
)

/** The names over the columns. A small screen has none: there each figure has its name beside it. */
@Composable
fun <T> TableHeading(
    columns: List<TableColumn<T>>,
    modifier: Modifier = Modifier,
) {
    if (Theme.smallScreen) return
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (column in columns) {
                val style = Theme.type.small.copy(textAlign = if (column.atEnd) TextAlign.End else TextAlign.Start)
                Words(column.title, Modifier.weight(column.weight), style, Theme.colours.quiet)
            }
        }
        Rule(color = Theme.colours.ink)
    }
}

/**
 * One row of a table. On a small screen the first column is what the row is about, and the others are under it, each
 * with its name.
 */
@Composable
fun <T> TableRow(
    columns: List<TableColumn<T>>,
    value: T,
    modifier: Modifier = Modifier,
    chosen: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val clickable =
        if (onClick == null) {
            // Its cells are read as one line.
            Modifier.semantics(mergeDescendants = true) {}
        } else {
            Modifier.selectable(selected = chosen, role = Role.Button, onClick = onClick)
        }
    val row =
        modifier
            .fillMaxWidth()
            .ground(if (chosen) Theme.colours.chosen else Color.Transparent)
            .then(clickable)
            .touchable(34.dp)
            .padding(vertical = 6.dp)
    if (Theme.smallScreen) {
        Column(row, Arrangement.spacedBy(2.dp)) {
            columns.firstOrNull()?.cell?.invoke(value)
            for (column in columns.drop(1)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Words(column.title, Modifier.weight(1f), Theme.type.small, Theme.colours.quiet)
                    column.cell(value)
                }
            }
        }
    } else {
        Row(row, Arrangement.spacedBy(12.dp), Alignment.Top) {
            for (column in columns) {
                Box(Modifier.weight(column.weight), if (column.atEnd) Alignment.TopEnd else Alignment.TopStart) {
                    column.cell(value)
                }
            }
        }
    }
}

/** A whole table: the names of the columns, which stay, over a [RowList] of its rows. */
@Composable
fun <T> Table(
    columns: List<TableColumn<T>>,
    rows: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    chosen: Any? = null,
    onChoose: ((T) -> Unit)? = null,
    later: ListPart = ListPart.Quiet,
    onNearEnd: () -> Unit = {},
) {
    Column(modifier) {
        TableHeading(columns)
        RowList(rows, key, state = state, chosen = chosen, onChoose = onChoose, later = later, onNearEnd = onNearEnd) { value ->
            TableRow(columns, value, chosen = key(value) == chosen, onClick = onChoose?.let { choose -> { choose(value) } })
        }
    }
}
