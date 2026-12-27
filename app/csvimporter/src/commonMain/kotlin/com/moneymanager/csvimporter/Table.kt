package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Strategy

/** A file's table as it was read: every row, the heading among them, and what is above it. */
class Table(
    val kind: FileKind,
    val fileName: String,
    val rows: List<List<String>>,
    val sheet: Int = 0,
    val sheetName: String? = null,
)

/** The row of [table] with this strategy's columns: all of `columns`, and none in neither `columns` nor `optional`. */
fun Strategy.heading(table: Table): Int? {
    val recognise = recognise ?: return null
    val required = recognise.columns.toSet()
    val allowed = required + recognise.optional
    if (required.isEmpty()) return null
    return table.rows
        .indexOfFirst { row ->
            val names = row.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            names.containsAll(required) && allowed.containsAll(names)
        }.takeIf { it >= 0 }
}

/** The rows below the heading, as the rules see them. Each knows the file's name as `{@file}`. */
fun Strategy.tableRows(
    table: Table,
    heading: Int,
    context: Context = Context(),
    traced: MutableList<LineTrace>? = null,
): List<Row> {
    val columns = table.rows[heading].map { it.trim() }
    val above =
        table.rows.take(heading).mapIndexed { index, values ->
            TextLine(values.dropLastWhile { it.isBlank() }.joinToString(","), 1, index + 1, SourceRow(table.sheet, index))
        }
    val withFile = context + everyRowFromText(above, traced) + mapOf(FILE to Fact(table.fileName))
    return table.rows
        .withIndex()
        .drop(heading + 1)
        .filter { [_, values] -> values.any { it.isNotBlank() } }
        .map { [index, values] -> TableRow(columns, values, SourceRow(table.sheet, index), withFile) }
}

/** Whether [table] is one of this strategy's files: its kind, its heading, its sheet, and each of `if` for at least one row. */
fun Strategy.fits(table: Table): Boolean {
    val recognise = recognise ?: return false
    if (recognise.kind != table.kind) return false
    if (recognise.sheet != null && table.sheetName != null && recognise.sheet != table.sheetName) return false
    val heading = heading(table) ?: return false
    if (recognise.conditions.isEmpty()) return true
    val compiled = Compiled()
    val rows = tableRows(table, heading)
    if (rows.isEmpty()) {
        // An empty export needs positive identifying evidence from the file context, not just a failing exclusion or blank column.
        val context = Context(mapOf(FILE to Fact(table.fileName)))
        val evaluation = Evaluation(TableRow(emptyList(), emptyList(), SourceRow(table.sheet, heading), context), emptyMap(), compiled)
        return recognise.conditions.all(evaluation::holds) &&
            recognise.conditions.any {
                !it.not && it.blank != true && evaluation.text(it.value)?.value?.isNotBlank() == true
            }
    }
    return recognise.conditions.all { condition -> rows.any { Evaluation(it, emptyMap(), compiled).holds(condition) } }
}

/** Every strategy that fits [table]. If there are several, a person chooses: a strategy never has a priority. */
fun recognise(
    strategies: List<Strategy>,
    table: Table,
): List<Strategy> = strategies.filter { it.fits(table) }

/** The name of the file, `{@file}`. */
const val FILE = "@file"
