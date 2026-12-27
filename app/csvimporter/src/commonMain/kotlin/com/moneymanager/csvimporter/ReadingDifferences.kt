package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Outcome
import com.moneymanager.domain.model.SourceRow

/** What a reading made of one row. */
sealed interface RowResult {
    /** It is, or is part of, the record at [record] of the reading. */
    data class Read(
        val record: Int,
    ) : RowResult

    data class LeftOut(
        val reason: String,
    ) : RowResult

    data class Unreadable(
        val reason: String,
    ) : RowResult

    /** No record, and nothing that says why: it gave only an account, a person or an order. */
    data object Nothing : RowResult
}

/** What became of each of [rows]. The reading has to have its trace, which knows the rows of a record that no line names. */
fun StrategyOutput.rowResults(rows: Collection<SourceRow>): Map<SourceRow, RowResult> {
    val read = HashMap<SourceRow, Int>()
    val traced = trace
    records.forEachIndexed { index, record ->
        val of =
            traced
                ?.records
                ?.getOrNull(index)
                ?.rows
                ?.flatMap { traced.rows[it].rows }
        for (row in of ?: record.lines.flatMap { it.rows }) if (row !in read) read[row] = index
    }
    val refused = unread.associate { it.row to it.reason }
    return rows.associateWith { row ->
        refused[row]?.let { RowResult.Unreadable(it) }
            ?: skipped[row]?.let { RowResult.LeftOut(it) }
            ?: read[row]?.let { RowResult.Read(it) }
            ?: RowResult.Nothing
    }
}

/** What happened to a row between two readings, those that lose something first. */
enum class DifferenceKind { UNREADABLE, DISAPPEARED, CHANGED, APPEARED }

/** Rows that differ alike: the same [part] of their records, or the same loss. */
data class ReadingDifference(
    val kind: DifferenceKind,
    /** The part of a record that changed, such as `description` or `own amount`. Empty for the other kinds. */
    val part: String,
    /** The first row's value before and after. */
    val before: String,
    val after: String,
    val rows: List<SourceRow>,
)

/**
 * How the records of [after] differ from those of [before], row by row, with rows that differ alike grouped. A record of
 * several rows is counted once, at its first. Both readings have to be traced.
 */
fun compareReadings(
    before: StrategyOutput,
    after: StrategyOutput,
    rows: List<SourceRow>,
): List<ReadingDifference> {
    val old = before.rowResults(rows)
    val new = after.rowResults(rows)
    val found = LinkedHashMap<Pair<DifferenceKind, String>, ReadingDifference>()
    val seen = HashSet<Pair<Int?, Int?>>()

    fun add(
        kind: DifferenceKind,
        part: String,
        was: String,
        now: String,
        row: SourceRow,
    ) {
        val group = found[kind to part]
        found[kind to part] = group?.copy(rows = group.rows + row) ?: ReadingDifference(kind, part, was, now, listOf(row))
    }
    for (row in rows) {
        val was = old.getValue(row)
        val now = new.getValue(row)
        val oldRecord = (was as? RowResult.Read)?.record
        val newRecord = (now as? RowResult.Read)?.record
        if ((oldRecord != null || newRecord != null) && !seen.add(oldRecord to newRecord)) continue
        when {
            now is RowResult.Unreadable && was !is RowResult.Unreadable -> {
                add(DifferenceKind.UNREADABLE, "", "", now.reason, row)
            }

            oldRecord != null && newRecord == null -> {
                add(DifferenceKind.DISAPPEARED, "", before.records[oldRecord].inShort(), "", row)
            }

            oldRecord == null && newRecord != null -> {
                add(DifferenceKind.APPEARED, "", "", after.records[newRecord].inShort(), row)
            }

            oldRecord != null && newRecord != null -> {
                val parts = before.partsOf(oldRecord)
                val others = after.partsOf(newRecord)
                for (part in (parts.keys + others.keys).distinct()) {
                    if (parts[part] != others[part]) {
                        add(DifferenceKind.CHANGED, part, parts[part].orEmpty(), others[part].orEmpty(), row)
                    }
                }
            }
        }
    }
    return found.values.sortedBy { it.kind }
}

/** Each part of a record as a person would read it, by name. */
private fun StrategyOutput.partsOf(index: Int): Map<String, String> {
    val record = records[index]
    val names =
        trace
            ?.records
            ?.getOrNull(index)
            ?.lines
            .orEmpty()
    return buildMap {
        put("time", record.time.inWords())
        put("description", record.description)
        record.identifiers.forEach { put("id ${it.type}", it.value) }
        record.refundOf.forEach { put("refunds ${it.type}", it.value) }
        record.attributes.forEach { [name, value] -> put(name, value) }
        record.fillOf?.let { put("order", it.value) }
        record.lines.forEachIndexed { at, line ->
            val name = names.getOrElse(at) { "line ${at + 1}" }
            put("$name amount", line.amountInWords())
            record.accountOf(line)?.let { put("$name account", it.inWords()) }
        }
        (record.outcome as? Outcome.Declined)?.let { put("didn't happen", it.reason) }
        if (record.gaps.isNotEmpty()) put("missing", record.gaps.joinToString { it.name })
    }
}

private fun ImportRecord.inShort(): String =
    listOfNotNull(time.inWords(), description.ifEmpty { null }, lines.firstOrNull()?.amountInWords()).joinToString("  ·  ")

/** The account of [line], which for a fee is that of the line it was charged on. */
fun ImportRecord.accountOf(line: ImportLine): AccountRecord? =
    when (val account = line.account) {
        is LineAccount.Reported -> account.record
        is LineAccount.FeeOf -> (lines.getOrNull(account.line)?.account as? LineAccount.Reported)?.record
    }

fun ImportLine.amountInWords(): String = "$amount ${asset.inWords()}"

fun EventTime.inWords(): String =
    when (this) {
        is EventTime.DateOnly -> date.toString()
        is EventTime.Exact -> instant.toString()
    }

fun AccountRecord.inWords(): String =
    names.firstOrNull()?.value ?: identifiers
        .firstOrNull()
        ?.value
        ?.toString()
        .orEmpty()

fun AssetRecord.inWords(): String =
    identifiers.firstNotNullOfOrNull {
        when (val identifier = it.value) {
            is AssetIdentifier.CurrencyCode -> identifier.code
            is AssetIdentifier.Ticker -> identifier.value
            else -> null
        }
    } ?: names.firstOrNull()?.value.orEmpty()
