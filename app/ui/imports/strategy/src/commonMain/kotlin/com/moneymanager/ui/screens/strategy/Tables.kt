package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.DatabaseTable
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Words

/** The tables of the SQLite sample, to write the query against, and which of their rows each row of the result came from. */
@Composable
internal fun Tables(
    state: EditorState,
    session: EditorSession,
) {
    if (state.tables.isEmpty()) {
        Quiet("Choose a SQLite file to see its tables.")
        return
    }
    val rowsFrom = state.draft?.rowsFrom.orEmpty()
    state.tables.forEach { table ->
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            Heading(table.name)
            Quiet(table.columns.joinToString())
            table.rows.forEach { row -> Words(row.joinToString("  |  "), maxLines = 1) }
            RowsFrom(table, rowsFrom, state, session)
        }
    }
}

/** The column that names a row of [table], and the column of the result that holds it. */
@Composable
private fun RowsFrom(
    table: DatabaseTable,
    rowsFrom: Map<String, List<Map<String, Value>>>,
    state: EditorState,
    session: EditorSession,
) {
    val keys = rowsFrom[table.name].orEmpty()
    val key = keys.firstOrNull()?.entries?.singleOrNull()
    if (keys.size > 1 || (keys.size == 1 && key?.value !is Value.Text)) {
        Quiet("How its rows are named is set in \"As text\".")
        return
    }
    val column = key?.key
    val template = (key?.value as? Value.Text)?.template.orEmpty()

    fun name(
        column: String?,
        template: String,
    ) = session.change { strategy ->
        val changed =
            if (column == null) {
                strategy.rowsFrom - table.name
            } else {
                strategy.rowsFrom + (table.name to listOf(mapOf(column to Value.Text(template))))
            }
        strategy.copy(rowsFrom = changed)
    }
    OneOf("Its rows are named by", listOf(null) + table.columns, column, { it ?: "nothing" }) { name(it, template) }
    if (column != null) {
        Column(Modifier.padding(start = 12.dp)) {
            TextInput(template, { name(column, it) }, "Which the result has as", placeholder = "{column}")
            state.unnamed[table.name]?.let { Quiet("$it rows of the result name no row of ${table.name}") }
        }
    }
}
