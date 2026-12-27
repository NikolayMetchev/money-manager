package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.regex.firstMatch
import com.moneymanager.regex.groupRange

/** A line of a PDF's text, or of a file above its table. [row] is where it is kept. */
class TextLine(
    val text: String,
    val page: Int,
    val line: Int,
    val row: SourceRow,
)

/**
 * The rows that [Strategy.text] makes of [lines]. A rule applies if its conditions hold and its `capture` fits the line, and its
 * named groups and `set` values belong to a new row, the row above, or every row. Several rules can apply to one line.
 */
fun Strategy.rowsFromText(
    lines: List<TextLine>,
    context: Context = Context(),
): List<Row> = madeFromText(lines, context).let { made -> made.rows.map { MadeRow(it.every + it.values, it.rows, context) } }

/** What the text rules captured from [lines]: what every row has, and each row's own values. */
internal class MadeText(
    val every: Map<String, Fact<String>>,
    val rows: List<MadeValues>,
)

internal class MadeValues(
    val values: Map<String, Fact<String>>,
    /** What every row of its document has. */
    val every: Map<String, Fact<String>>,
    val rows: Set<SourceRow>,
)

internal fun Strategy.madeFromText(
    lines: List<TextLine>,
    context: Context = Context(),
    traced: MutableList<LineTrace>? = null,
): MadeText {
    val rows = TextRows(Compiled(), context)
    for (line in lines) {
        val applied = mutableListOf<Int>()
        val captured = mutableListOf<Captured>()
        for ([index, rule] in text.withIndex()) {
            rows.apply(rule, line)?.let { found ->
                applied += index
                found.forEach { [name, value] -> captured += Captured(index, name, value.first, value.second) }
            }
        }
        traced?.add(LineTrace(line, applied, captured))
    }
    return MadeText(rows.every, rows.documented())
}

/**
 * What the text rules capture for every row from [lines] above a table's heading, where banks put the sort code and the account
 * number. A line is its cells, joined by commas.
 */
internal fun Strategy.everyRowFromText(
    lines: List<TextLine>,
    traced: MutableList<LineTrace>? = null,
): Map<String, Fact<String>> = madeFromText(lines, traced = traced).every

private class TextRows(
    val compiled: Compiled,
    val context: Context,
) {
    val every = LinkedHashMap<String, Fact<String>>()
    val made = mutableListOf<Pair<LinkedHashMap<String, Fact<String>>, MutableSet<SourceRow>>>()

    /** The rows of the documents before this one, each with what every row of its document has. */
    private val ended = mutableListOf<MadeValues>()

    /** Where the rows of the current document begin. */
    private var begins = 0

    fun documented(): List<MadeValues> = ended + current()

    private fun current() = made.drop(begins).map { [values, sourceRows] -> MadeValues(values, every, sourceRows) }

    private val above get() = made.takeIf { it.size > begins }?.last()

    private fun nextDocument() {
        ended += current().map { MadeValues(it.values, every.toMap(), it.rows) }
        begins = made.size
        every.clear()
    }

    /** Null if [rule] doesn't fit [line]; else what it gave, with where in the line it captured it. */
    fun apply(
        rule: Rule,
        line: TextLine,
    ): Map<String, Pair<String, IntRange?>>? {
        val place = listOf(Place.Cell(line.row.sheet, line.row.row, 0))
        val lineContext =
            context +
                mapOf(
                    "@text" to Fact(line.text, place),
                    "@page" to Fact(line.page.toString(), place),
                    "@line" to Fact(line.line.toString(), place),
                )
        // What has been captured so far: the row above, then what every row has.
        val current = above?.first.orEmpty()
        val before = Evaluation(MadeRow(every + current, setOf(line.row), lineContext), emptyMap(), compiled)
        if (!rule.conditions.all { before.holds(it) }) return null
        val spans = mutableMapOf<String, IntRange>()
        val captured = rule.then.capture?.let { capture(it, line.text, place, spans) ?: return null } ?: LinkedHashMap()
        val after = Evaluation(MadeRow(every + current + captured, setOf(line.row), lineContext), emptyMap(), compiled)
        for ([name, value] in rule.then.set) after.text(value)?.let { captured[name] = it }
        when (rule.then.row ?: TextRow.SAME) {
            TextRow.NEW -> {
                made += LinkedHashMap(captured) to mutableSetOf(line.row)
            }

            TextRow.SAME -> {
                val row = above ?: return emptyMap()
                captured.forEach { [name, value] -> row.first.keepFirst(name, value) }
                row.second += line.row
            }

            TextRow.EVERY -> {
                captured.forEach { [name, value] -> every.keepFirst(name, value) }
            }

            TextRow.DOCUMENT -> {
                nextDocument()
                captured.forEach { [name, value] -> every.keepFirst(name, value) }
            }
        }
        return captured.entries.associate { [name, value] -> name to (value.value to spans[name]) }
    }

    /** The named groups of [pattern] in [text], or null if it doesn't fit. A blank group is left out. */
    private fun capture(
        pattern: String,
        text: String,
        place: List<Place>,
        spans: MutableMap<String, IntRange>,
    ): LinkedHashMap<String, Fact<String>>? {
        val match = compiled.regex(pattern).firstMatch(text) ?: return null
        val groups = match.groups as? MatchNamedGroupCollection
        val captured = LinkedHashMap<String, Fact<String>>()
        for (name in groupNames(pattern)) {
            val whole = groups?.get(name)?.value
            val value = whole?.trim()
            if (!value.isNullOrEmpty()) {
                captured[name] = Fact(value, place)
                // The span is of what is kept, without the space around it.
                match.groupRange(name)?.let { range ->
                    val start = range.first + whole.indexOf(value)
                    spans[name] = start until start + value.length
                }
            }
        }
        return captured
    }
}

/** The names of a pattern's groups, in order and once each. */
internal fun groupNames(pattern: String): List<String> =
    GROUP_NAME
        .findAll(pattern)
        .map { it.groupValues[1] }
        .distinct()
        .toList()

private val GROUP_NAME = Regex("""\(\?<([a-zA-Z][a-zA-Z0-9]*)>""")
