package com.moneymanager.screens.cli

import com.github.ajalt.mordant.rendering.Whitespace
import com.github.ajalt.mordant.rendering.Widget
import com.github.ajalt.mordant.widgets.Text

// The text of one transaction, in the words a person reads (docs/v2/design/ui/README.md, "Words").

/** Who says so: the institution, else the strategy that read the source, else its name. */
private val SourceJson.who: String
    get() = institution ?: strategy ?: name.ifEmpty { "you" }

private val SourceJson.where: String
    get() = if (name.isEmpty()) "typed" else name + if (removed) " (removed)" else ""

internal fun TransactionDetailJson.toText(): Widget {
    val text =
        buildString {
            appendLine("Transaction $id, $date: $description")
            voidReason?.let { appendLine("Didn't happen: $it") }
            category?.let { appendLine("Category: ${it.name}") }
            attributes.forEach { appendLine("${it.type}: ${it.value}") }
            appendLine()
            legs.forEach { leg ->
                appendLine("${leg.account}: ${leg.amount} ${leg.asset}")
                leg.workedOut?.let { appendLine("  Worked out: $it") }
                leg.parts.forEach { appendLine("  Made of: ${it.description} ${it.amount}") }
                leg.why.forEach { appendWhy(it) }
            }
            records.forEach { record ->
                appendLine()
                appendLine("${record.source.who} says, ${record.date} (${record.source.where}): ${record.description}")
                record.lines.forEach { appendLine("  ${it.account}: ${it.amount} ${it.asset}") }
            }
        }
    return Text(text.trimEnd(), whitespace = Whitespace.PRE_WRAP)
}

private fun StringBuilder.appendWhy(why: EvidenceJson) {
    appendLine("  Because, according to ${why.source.who} (${why.source.where}): ${why.description}")
    why.rows.forEach { row ->
        // A star marks the cells that were read.
        val cells = row.cells.joinToString(" | ") { if (it.used) "*${it.value}" else it.value }
        appendLine("    row ${row.row}: $cells")
    }
    why.items.forEach { appendLine("    ${it.url} ${it.path}") }
}
