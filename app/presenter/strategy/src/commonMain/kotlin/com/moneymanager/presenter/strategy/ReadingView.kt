package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.RowResult
import com.moneymanager.csvimporter.Sample
import com.moneymanager.csvimporter.StrategyOutput
import com.moneymanager.csvimporter.accountOf
import com.moneymanager.csvimporter.inWords
import com.moneymanager.csvimporter.rowResults
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.EntityRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.Outcome
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.importengineapi.PdfLineBox
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.figure
import com.moneymanager.presenter.parts.timeText
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime

enum class RowStanding { READ, LEFT_OUT, UNREADABLE, NOTHING }

data class RowView(
    val row: SourceRow,
    /** Its number in the file, the heading and what is above it counted. */
    val number: Int,
    val cells: List<String>,
    val standing: RowStanding,
    /** Why it was left out or can't be read. */
    val reason: String?,
    /** The rules whose conditions hold for it, numbered from 0. */
    val rules: List<Int>,
)

/** What a rule does on the sample. */
data class RuleUse(
    val rows: Int,
    /** Whether everything it would say of those rows had been said by an earlier one. */
    val alwaysSaidFirst: Boolean,
)

data class TextLineView(
    val number: Int,
    val text: String,
    val rules: List<Int>,
    /** The page of a PDF, counted from 1. */
    val page: Int = 1,
    /** Each value that a rule gave on it, by name. */
    val captured: List<Pair<String, String>> = emptyList(),
    /** Where it is on the page of a PDF, where that is known. */
    val box: PdfLineBox? = null,
) {
    /** It has something written as money, so a rule that misses it may miss a payment. */
    val looksPaid: Boolean get() = MONEY.containsMatchIn(text)

    /** It has an amount, and no rule catches it. */
    val missed: Boolean get() = rules.isEmpty() && looksPaid
}

private val MONEY = Regex("""\d[\d,]*\.\d{2}(?!\d)""")

/** One part of what a row becomes, with the rule that gave it, numbered from 0. */
data class RecordPart(
    val label: String,
    val value: String,
    val rule: Int?,
)

data class RowDetail(
    val row: RowView,
    val parts: List<RecordPart>,
    /** The columns whose cells the record's amounts were read from. */
    val used: Set<Int>,
    /** How many rows the record is made of, itself included. */
    val joined: Int,
)

/** A whole sample as one strategy reads it. */
class ReadingView(
    val columns: List<String>,
    val rows: List<RowView>,
    records: Int,
    val lines: List<TextLineView>,
    internal val output: StrategyOutput,
    internal val results: Map<SourceRow, RowResult>,
    internal val sample: Sample,
    /** For a download, the request whose items these are. Null for the whole sample. */
    private val request: String? = null,
    /** What a row of the sample is called. */
    val what: String = "row",
) {
    val leftOut: Int = rows.count { it.standing == RowStanding.LEFT_OUT }
    val unreadable: Int = rows.count { it.standing == RowStanding.UNREADABLE }

    /** The line at the top: always over the whole sample. */
    val verdict: String =
        listOfNotNull(
            count(rows.size, what) + ": " + count(records, "record"),
            "$leftOut left out".takeIf { leftOut > 0 },
            "$unreadable can't be read".takeIf { unreadable > 0 },
        ).joinToString(", ") + if (unreadable == 0) ". Every $what is read." else "."

    /** By rule, over [textRules] or the rules of records. */
    fun ruleUse(textRules: Boolean): Map<Int, RuleUse> {
        val trace = output.trace ?: return emptyMap()
        val traced = trace.rows.filter { request == null || it.request == request }
        if (textRules) {
            return trace.lines
                .flatMap { it.applied }
                .groupingBy { it }
                .eachCount()
                .mapValues { RuleUse(it.value, alwaysSaidFirst = false) }
        }
        val applied =
            traced
                .flatMap { it.applied }
                .groupingBy { it }
                .eachCount()
        val gave =
            traced
                .flatMap { row -> row.parts.values + listOfNotNull(row.skippedBy) + row.entities }
                .toSet()
        val shadowed = traced.flatMap { it.alreadySaid.keys }.toSet()
        return applied.mapValues { [rule, rows] -> RuleUse(rows, rule !in gave && rule in shadowed) }
    }

    fun detail(row: SourceRow): RowDetail? {
        val view = rows.firstOrNull { it.row == row } ?: return null
        val trace = output.trace
        val rowTrace = trace?.rows?.firstOrNull { row in it.rows }
        val result = results[row]
        if (result !is RowResult.Read) {
            val said =
                output.entities.takeIf { result == RowResult.Nothing }.orEmpty().mapIndexedNotNull { index, entity ->
                    rowTrace?.entities?.getOrNull(index)?.let { RecordPart("By itself", entity.inShort(), it) }
                }
            val why = listOfNotNull(view.reason?.let { RecordPart("Because", it, rowTrace?.skippedBy) })
            return RowDetail(view, why + said, emptySet(), 1)
        }
        val record = output.records[result.record]
        val recordTrace = trace?.records?.getOrNull(result.record)
        val rowsOf = recordTrace?.rows?.mapNotNull { trace.rows.getOrNull(it) } ?: listOfNotNull(rowTrace)

        fun rule(part: String): Int? = rowsOf.firstNotNullOfOrNull { it.parts[part] }
        val used =
            record.lines
                .asSequence()
                .flatMap { it.places }
                .mapNotNull { sample.columnOf(row, it) }
                .toSet()
        return RowDetail(view, record.parts(recordTrace?.lines.orEmpty(), ::rule), used, maxOf(rowsOf.size, 1))
    }
}

private fun ImportRecord.parts(
    names: List<String>,
    rule: (String) -> Int?,
): List<RecordPart> =
    buildList {
        add(RecordPart("Date", time.written(), rule("time")))
        if (description.isNotEmpty()) add(RecordPart("Description", "\"$description\"", rule("description")))
        lines.forEachIndexed { index, line ->
            val name = names.getOrElse(index) { "line ${index + 1}" }
            val account = accountOf(line)?.inWords().orEmpty().ifEmpty { "The chosen account" }
            add(RecordPart(line.label(account), line.written(), rule("lines.$name.amount") ?: rule("lines.$name.account")))
            line.subLines.forEachIndexed { at, part ->
                add(RecordPart("  ${part.description}", part.amount.toString(), rule("lines.$name.$at")))
            }
        }
        identifiers.forEach { add(RecordPart("Id ${it.type}", it.value, rule("identifiers.${it.type}=${it.value}"))) }
        refundOf.forEach { add(RecordPart("Refunds ${it.type}", it.value, rule("refundOf.${it.type}=${it.value}"))) }
        attributes.forEach { [name, value] -> add(RecordPart(name, value, rule("attributes.$name"))) }
        gaps.forEach { add(RecordPart("Missing", it.name, rule("gaps.${it.name}"))) }
        (outcome as? Outcome.Declined)?.let { add(RecordPart("Didn't happen", it.reason, rule("void"))) }
    }

private fun ImportLine.label(account: String): String =
    when (val standing = standing) {
        Standing.Own -> {
            "$account, this account"
        }

        Standing.Claimed -> {
            "$account, the other side"
        }

        is Standing.Stated -> {
            when (standing.figure) {
                is StatedFigure.Balance -> "Balance of $account"
                is StatedFigure.Worth -> "What $account is worth"
                is StatedFigure.Total -> "Total"
            }
        }
    }

private fun ImportLine.written(): String {
    val decimals = if (asset.identifiers.any { it.value is AssetIdentifier.CurrencyCode }) CURRENCY_DECIMALS else 0
    val signs = if (standing is Standing.Stated) Signs.BALANCE else Signs.CHANGE
    return figure(amount, asset.inWords(), decimals, signs).toString()
}

internal fun EventTime.written(): String =
    when (this) {
        is EventTime.DateOnly -> {
            dateText(date)
        }

        is EventTime.Exact -> {
            val local = instant.toLocalDateTime(TimeZoneContext.System.currentTimeZone())
            "${dateText(local.date)}, ${timeText(local.time)}"
        }
    }

private const val CURRENCY_DECIMALS = 2

private fun EntityRecord.inShort(): String =
    names.firstOrNull()?.value ?: identifiers
        .firstOrNull()
        ?.value
        ?.toString()
        .orEmpty()

internal fun count(
    number: Int,
    what: String,
): String = "$number $what${if (number == 1) "" else "s"}"

internal fun Sample.view(what: String = "row"): ReadingView {
    val columns = sheets.flatMap { it.columns }.distinct()
    val cells = sheets.flatMap { sheet -> sheet.cells.entries.map { it.key to it.value } }
    val results = output.rowResults(cells.map { it.first })
    val applied =
        output.trace
            ?.rows
            .orEmpty()
            .flatMap { row -> row.rows.map { it to row.applied } }
            .toMap()
    val rows =
        cells.map { [row, values] ->
            val result = results.getValue(row)
            RowView(
                row,
                row.row + 1,
                values,
                when (result) {
                    is RowResult.Read -> RowStanding.READ
                    is RowResult.LeftOut -> RowStanding.LEFT_OUT
                    is RowResult.Unreadable -> RowStanding.UNREADABLE
                    RowResult.Nothing -> RowStanding.NOTHING
                },
                when (result) {
                    is RowResult.LeftOut -> result.reason
                    is RowResult.Unreadable -> result.reason
                    else -> null
                },
                applied[row].orEmpty(),
            )
        }
    val lines =
        output.trace
            ?.lines
            .orEmpty()
            .map { line ->
                TextLineView(
                    line.line.line,
                    line.line.text,
                    line.applied,
                    line.line.page,
                    line.captured.map { it.name to it.value },
                    boxes[line.line.row],
                )
            }
    return ReadingView(columns, rows, output.records.size, lines, output, results, this, what = what)
}

/** The items of one request of a download, under that request's fields. */
internal fun ReadingView.ofRequest(name: String): ReadingView {
    val sheet = sample.sheets.firstOrNull { it.name == name }
    val items = sheet?.cells?.keys.orEmpty()
    val made =
        output.trace
            ?.records
            .orEmpty()
            .count { record ->
                record.rows.firstOrNull()?.let {
                    output.trace
                        ?.rows
                        ?.getOrNull(it)
                        ?.request
                } == name
            }
    return ReadingView(
        sheet?.columns.orEmpty(),
        rows.filter { it.row in items }.mapIndexed { at, row -> row.copy(number = at + 1) },
        made,
        emptyList(),
        output,
        results,
        sample,
        name,
        "item",
    )
}

/** How many items the sample has of the request called [name]. */
fun EditorState.itemCount(name: String): Int? =
    reading
        ?.sample
        ?.sheets
        ?.firstOrNull { it.name == name }
        ?.cells
        ?.size
