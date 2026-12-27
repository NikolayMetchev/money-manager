package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import kotlinx.datetime.TimeZone

/** A part of a first strategy that can be guessed from a table. */
enum class GuessedPart { DATE, AMOUNT, DESCRIPTION, NAME, BALANCE, CURRENCY }

/** A first strategy for a file that nothing recognises, and what was guessed to make it. */
class StrategyGuess(
    val strategy: Strategy,
    /** The column or columns each part was taken from. */
    val took: Map<GuessedPart, List<String>>,
    /** What couldn't be guessed, and is left to the person. A file needn't have a balance or a currency. */
    val open: Set<GuessedPart>,
    /** The other formats that fit every date, where day first and month first both do. */
    val otherDateFormats: List<String>,
)

/** The date formats that read every one of [values] that isn't blank, the likeliest first. None if there are no values. */
fun fittingDateFormats(values: List<String>): List<String> {
    val present = values.filter { it.isNotBlank() }
    if (present.isEmpty()) return emptyList()
    return DATE_FORMATS.filter { spec ->
        val format = TimeFormat.of(spec)
        present.all { value -> format.parse(value, TimeZone.UTC, null).plausible() }
    }
}

// A two-digit year read as four would be in the first century.
private fun EventTime?.plausible(): Boolean =
    when (this) {
        null -> false
        is EventTime.DateOnly -> date.year >= EARLIEST_YEAR
        is EventTime.Exact -> instant.epochSeconds >= 0
    }

/**
 * A guess at a strategy for [table], called [name]: its kind and columns, and one rule with what the columns seem to hold.
 * [currency] is used where no column names one. The account is chosen when the file is added.
 */
fun guessStrategy(
    table: Table,
    name: String,
    currency: String?,
): StrategyGuess = Guesser(table, currency).guess(name)

private class Column(
    val name: String,
    val values: List<String>,
) {
    val present = values.filter { it.isNotBlank() }
    val amounts = present.map { parseAmount(it) }
    val isAmount = present.isNotEmpty() && amounts.all { it != null }

    fun says(vararg words: String) = words.any { name.contains(it, ignoreCase = true) }
}

private class Guesser(
    table: Table,
    private val currency: String?,
) {
    private val kind = table.kind
    private val sheet = table.sheetName
    private val heading = headingRow(table.rows)
    private val names =
        table.rows
            .getOrNull(heading)
            .orEmpty()
            .map { it.trim() }
    private val rows = table.rows.drop(heading + 1).filter { row -> row.any { it.isNotBlank() } }
    private val columns =
        names.mapIndexedNotNull { index, name ->
            if (name.isEmpty()) null else Column(name, rows.map { it.getOrNull(index).orEmpty() })
        }
    private val used = mutableSetOf<Column>()
    private val took = LinkedHashMap<GuessedPart, List<String>>()

    fun guess(name: String): StrategyGuess {
        val date = date()
        val currencies = currencyColumn { column -> column.present.isNotEmpty() && column.present.all { CODE.matches(it) } }
        // A balance is told from an amount by adding up, so it is looked for with each candidate.
        val [amount, balance] = amountAndBalance()
        val text = columns.filter { it !in used && !it.isAmount && it.present.isNotEmpty() }
        val named = text.firstOrNull { it.says("name", "payee", "merchant", "counterparty") }
        val described =
            text.firstOrNull { it !== named && it.says("description", "reference", "detail", "memo", "narrative") }
                ?: text.filter { it !== named }.maxByOrNull { it.present.distinct().size }
        named?.let { took[GuessedPart.NAME] = listOf(it.name) }
        described?.let { took[GuessedPart.DESCRIPTION] = listOf(it.name) }
        val asset =
            currencies?.let { AssetPart(currency = column(it)) }
                ?: currency?.let { AssetPart(currency = Value.Text(it)) }
        val other = named ?: described
        val lines = LinkedHashMap<String, LinePart>()
        lines["own"] = LinePart(standing = LineIs.OWN, account = LineAccountPart.Chosen, asset = asset, amount = amount)
        lines["other"] =
            LinePart(
                standing = LineIs.CLAIMED,
                account = other?.let { LineAccountPart.Described(AccountPart(name = column(it))) },
            )
        if (balance != null) {
            lines["balance"] = LinePart(standing = LineIs.BALANCE, account = LineAccountPart.Chosen, amount = column(balance))
        }
        val strategy =
            Strategy(
                name = name,
                recognise = Recognise(kind, columns = columns.map { it.name }, sheet = sheet.takeIf { kind == FileKind.EXCEL }),
                rules =
                    listOf(
                        Rule(
                            name = "Everything",
                            then =
                                Then(
                                    time = date?.let { [column, formats] -> Value.Time(column(column), listOf(formats.first())) },
                                    description =
                                        listOfNotNull(described, named)
                                            .map { column(it) }
                                            .let { if (it.size > 1) Value.FirstOf(it) else it.singleOrNull() },
                                    lines = lines,
                                ),
                        ),
                    ),
            )
        val open =
            listOfNotNull(
                GuessedPart.DATE.takeIf { date == null },
                GuessedPart.AMOUNT.takeIf { amount == null },
                GuessedPart.DESCRIPTION.takeIf { described == null },
                GuessedPart.NAME.takeIf { named == null },
                GuessedPart.CURRENCY.takeIf { asset == null },
            ).toSet()
        val formats = date?.second.orEmpty()
        val chosen = formats.firstOrNull()
        val others =
            formats.drop(1).filter { chosen != null && dayAndMonthSwapped(it, chosen) }
        return StrategyGuess(strategy, took, open, others)
    }

    private fun column(column: Column): Value = Value.Text("{${column.name}}")

    private fun currencyColumn(fits: (Column) -> Boolean): Column? =
        columns.firstOrNull { it !in used && fits(it) }?.also {
            used += it
            took[GuessedPart.CURRENCY] = listOf(it.name)
        }

    /** The column of dates and the formats that fit it, preferring one that says it is a date. */
    private fun date(): Pair<Column, List<String>>? {
        val dated = columns.mapNotNull { column -> fittingDateFormats(column.values).takeIf { it.isNotEmpty() }?.let { column to it } }
        val found = dated.firstOrNull { it.first.says("date", "time", "completed") } ?: dated.firstOrNull() ?: return null
        used += found.first
        took[GuessedPart.DATE] = listOf(found.first.name)
        return found
    }

    private fun amountAndBalance(): Pair<Value?, Column?> {
        val numbers = columns.filter { it !in used && it.isAmount }
        val out = numbers.firstOrNull { it.says("paid out", "money out", "debit", "withdraw") }
        val into = numbers.firstOrNull { it !== out && it.says("paid in", "money in", "credit", "deposit") }
        val signed =
            if (out != null && into != null) {
                null
            } else {
                numbers.firstOrNull { it.says("amount", "value") }
                    ?: numbers.firstOrNull { !it.says("balance") }
            }
        val movements: List<BigDecimal?> =
            rows.indices.map { index ->
                if (signed != null) {
                    parseAmount(signed.values[index])
                } else if (out != null && into != null) {
                    val paidIn = parseAmount(into.values[index]) ?: BigDecimal.ZERO
                    val paidOut = parseAmount(out.values[index]) ?: BigDecimal.ZERO
                    paidIn - paidOut.abs()
                } else {
                    null
                }
            }
        val parts = listOfNotNull(signed, into, out)
        val balance = numbers.firstOrNull { it !in parts && addsUp(it, movements) }
        val amount =
            when {
                signed != null -> column(signed)
                out != null && into != null -> Value.Sum(listOf(column(into), Value.Text("-{${out.name}}")))
                else -> null
            }
        used += parts
        balance?.let {
            used += it
            took[GuessedPart.BALANCE] = listOf(it.name)
        }
        if (amount != null) took[GuessedPart.AMOUNT] = if (signed != null) listOf(signed.name) else parts.map { it.name }
        return amount to balance
    }

    /** Whether each balance is the one before it and the movement, with the rows in either order. */
    private fun addsUp(
        column: Column,
        movements: List<BigDecimal?>,
    ): Boolean {
        val balances = column.values.map { parseAmount(it) }

        fun fits(
            newer: Int,
            older: Int,
        ): Boolean {
            val after = balances[newer] ?: return false
            val before = balances[older] ?: return false
            val moved = movements[newer] ?: return false
            return (before + moved).compareTo(after) == 0
        }
        val pairs = balances.size - 1
        if (pairs < 1) return false
        val downwards = (0 until pairs).count { fits(it + 1, it) }
        val upwards = (0 until pairs).count { fits(it, it + 1) }
        // Most rows, as a file can leave one out or order a day's rows its own way.
        return maxOf(downwards, upwards).toDouble() / pairs >= MOST_ROWS
    }
}

/** The first of the rows with the most cells whose cells are all names rather than numbers. */
private fun headingRow(rows: List<List<String>>): Int {
    val first = rows.take(HEADING_WITHIN)
    val width = first.maxOfOrNull { row -> row.count { it.isNotBlank() } } ?: 0
    return first
        .indexOfFirst { row -> row.count { it.isNotBlank() } == width && row.none { it.isNotBlank() && parseAmount(it) != null } }
        .coerceAtLeast(0)
}

private fun dayFirst(format: String) = format.startsWith("d")

private val DATE_FORMATS =
    listOf(
        "dd/MM/yyyy",
        "MM/dd/yyyy",
        "yyyy-MM-dd",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "dd/MM/yyyy HH:mm:ss",
        "dd/MM/yyyy HH:mm",
        "MM/dd/yyyy HH:mm:ss",
        "dd-MM-yyyy",
        "MM-dd-yyyy",
        "dd.MM.yyyy",
        "yyyy/MM/dd",
        "dd MMM yyyy",
        "dd-MMM-yyyy",
        "dd/MM/yy",
        "MM/dd/yy",
        "dd MMM yy",
        "yyyyMMdd",
        "iso",
    )
private val CODE = Regex("[A-Z]{3}")
private const val EARLIEST_YEAR = 1900
private const val HEADING_WITHIN = 30
private const val MOST_ROWS = 0.75

/** How many of [values] one of [formats] reads. A format that isn't valid reads none. */
fun countFitting(
    values: List<String>,
    formats: List<String>,
): Int {
    val compiled = formats.mapNotNull { runCatching { TimeFormat.of(it) }.getOrNull() }
    return values.count { value -> compiled.any { it.parse(value, TimeZone.UTC, null) != null } }
}

/** Whether the two formats read the day and the month in opposite orders. */
fun dayAndMonthSwapped(
    first: String,
    second: String,
): Boolean = dayFirst(first) != dayFirst(second)
