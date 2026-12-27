package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceRow

/**
 * Which rule gave what, kept only when a reading is asked to explain itself. Rules are numbered from 0 as their list has
 * them. A part is named as a rule's `then` writes it: `time`, `description`, `lines.own.amount`, `attributes.Type`,
 * `order.side`, `set.payee`, `record`; one of several of a kind also says which, as `identifiers.payment id=p_1` and
 * `gaps.fee`.
 */
class Trace(
    /** One for each row that was read, or each item of a response. */
    val rows: List<RowTrace> = emptyList(),
    /** One for each record of the reading, in the same order. */
    val records: List<RecordTrace> = emptyList(),
    /** For a PDF or the lines above a table, what the text rules did with each line. */
    val lines: List<LineTrace> = emptyList(),
) {
    operator fun plus(other: Trace): Trace =
        Trace(
            rows + other.rows,
            records + other.records.map { it.copy(rows = it.rows.map { row -> row + rows.size }) },
            lines + other.lines,
        )
}

/** What the rules did with one row. */
class RowTrace(
    val rows: Set<SourceRow>,
    /** For an item of a response, the request whose rules these are. */
    val request: String?,
    /** The rules whose conditions held. */
    val applied: List<Int>,
    /** The rule that gave each part. */
    val parts: Map<String, Int>,
    /** For each rule, the parts it had something to say about, which an earlier one had said already. */
    val alreadySaid: Map<Int, Set<String>>,
    /** The rule that left the row out. */
    val skippedBy: Int?,
    /** The rule of each account and person of the row alone, in the order they were reported. */
    val entities: List<Int>,
    /** What the rules remembered of the row with `set`, by name. */
    val sets: Map<String, Fact<String>> = emptyMap(),
)

/** What one record was made of. */
data class RecordTrace(
    /** Its rows, as indexes of [Trace.rows], in order: a part is that of the first of them that has it. */
    val rows: List<Int>,
    /** The name of each of its lines, in the order of the record's lines. */
    val lines: List<String>,
    /** The name of each part of each of those lines. */
    val subLines: List<List<String>>,
    /** For each line whose amount was worked out to make the record add up, the lines it was worked out from. */
    val workedOut: Map<String, List<String>>,
)

/** What the text rules did with one line. */
class LineTrace(
    val line: TextLine,
    /** The rules that fit it. A line that none fits has none. */
    val applied: List<Int>,
    val captured: List<Captured>,
)

/** A value a text rule gave on a line. */
class Captured(
    val rule: Int,
    val name: String,
    val value: String,
    /** Where it is in the line's text, or null for one the rule set rather than captured. */
    val span: IntRange?,
)

/** Collects the [RowTrace] of one row as its rules run. */
internal class RowTracing {
    val applied = mutableListOf<Int>()
    val parts = LinkedHashMap<String, Int>()
    val alreadySaid = LinkedHashMap<Int, LinkedHashSet<String>>()
    val entities = mutableListOf<Int>()
    var skippedBy: Int? = null
    var sets: Map<String, Fact<String>> = emptyMap()

    fun said(
        part: String,
        rule: Int,
    ) {
        if (part !in parts) parts[part] = rule else alreadySaid.getOrPut(rule) { LinkedHashSet() } += part
    }

    fun toTrace(
        rows: Set<SourceRow>,
        request: String?,
    ) = RowTrace(rows, request, applied, parts, alreadySaid, skippedBy, entities, sets)
}

/** The parts of a record that this piece holds. */
internal fun Piece.parts(): List<String> =
    buildList {
        if (time != null) add("time")
        if (description != null) add("description")
        identifiers.forEach { add("identifiers.${it.type}=${it.value}") }
        refundOf.forEach { add("refundOf.${it.type}=${it.value}") }
        if (fillOf != null) add("fillOf")
        attributes.keys.forEach { add("attributes.$it") }
        for ([name, line] in lines) {
            mapOf(
                "is" to line.standing,
                "account" to line.account,
                "asset" to line.asset,
                "amount" to line.amount,
                "feeOf" to line.feeOf,
                "exchanged" to line.exchanged,
                "partOf" to line.partOf,
                "description" to line.description,
                "figures" to line.figures.ifEmpty { null },
                "at" to line.at,
                "period" to line.period,
            ).forEach { [part, value] -> if (value != null) add("lines.$name.$part") }
        }
        if (void != null) add("void")
        gaps.forEach { add("gaps.${it.name}") }
        if (allBalances != null) add("allBalances")
        if (payPeriod != null) add("payPeriod")
        mapOf(
            "number" to order.number,
            "account" to order.account,
            "placed" to order.placed,
            "side" to order.side,
            "asset" to order.asset,
            "against" to order.against,
            "state" to order.state,
            "quantity" to order.quantity,
            "quantityAgainst" to order.quantityAgainst,
            "limit" to order.limit,
        ).forEach { [part, value] -> if (value != null) add("order.$part") }
        if (key != null) add("record")
    }
