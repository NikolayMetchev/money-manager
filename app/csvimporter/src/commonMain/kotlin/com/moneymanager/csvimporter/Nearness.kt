package com.moneymanager.csvimporter

import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Strategy

/** How near a file is to being one of a strategy's. */
class Nearness(
    val strategy: Strategy,
    /** Columns that the strategy needs and the file hasn't; of a SQLite file, tables. */
    val missing: List<String>,
    /** How many of those the strategy needs. */
    val needed: Int,
    /** Columns of the file that the strategy doesn't know. */
    val unknown: List<String>,
    /** The conditions of its `if` that hold for no row. */
    val failed: List<Condition>,
) {
    /** The file has all that the strategy needs, and columns besides that it was never told of, as after a bank adds one. */
    val onlyNewColumns: Boolean get() = needed > 0 && missing.isEmpty() && failed.isEmpty() && unknown.isNotEmpty()

    /** How much of what the strategy and the file say of each other is right, from 0 to 1. */
    val score: Double
        get() {
            val all = needed + unknown.size + (strategy.recognise?.conditions?.size ?: 0)
            val right = needed - missing.size + (strategy.recognise?.conditions?.size ?: 0) - failed.size
            return if (all == 0) 0.0 else right.toDouble() / all
        }
}

/**
 * How near [table] is to being one of this strategy's files. Null for another kind of file, and for a table that has none
 * of its columns: nothing is near about it.
 */
fun Strategy.nearness(table: Table): Nearness? {
    val recognise = recognise ?: return null
    if (recognise.kind != table.kind) return null
    val heading = nearestHeading(table) ?: return null
    val names =
        table.rows[heading]
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    val missing = recognise.columns.filter { it !in names }
    if (recognise.columns.isNotEmpty() && missing.size == recognise.columns.size) return null
    val unknown = names.filter { it !in recognise.columns && it !in recognise.optional }.distinct()
    val rows = tableRows(table, heading)
    return Nearness(this, missing, recognise.columns.size, unknown, failedConditions(rows))
}

private fun Strategy.failedConditions(rows: List<Row>): List<Condition> {
    val compiled = Compiled()
    return recognise?.conditions.orEmpty().filter { condition ->
        rows.none { Evaluation(it, emptyMap(), compiled).holds(condition) }
    }
}

/** The row that has most of the strategy's columns, for a file that lacks some or has others; else the first that says anything. */
internal fun Strategy.nearestHeading(table: Table): Int? {
    val named = recognise?.let { (it.columns + it.optional).toSet() }.orEmpty()
    val best = table.rows.indices.maxByOrNull { index -> table.rows[index].count { it.trim() in named } } ?: return null
    return best.takeIf { table.rows[it].any { cell -> cell.trim() in named } }
        ?: table.rows.indexOfFirst { row -> row.any { it.isNotBlank() } }.takeIf { it >= 0 }
}

/**
 * The [most] strategies among [strategies] that this file is nearest to, the nearest first; none if it is near none. Throws
 * as reading the file does.
 */
suspend fun OpenedFile.nearness(
    strategies: List<Strategy>,
    most: Int = 3,
): List<Nearness> {
    val found =
        when (kind) {
            FileKind.PDF -> pdfNearness(strategies)
            FileKind.SQLITE -> sqliteNearness(strategies)
            else -> strategies.mapNotNull { strategy -> sheets().mapNotNull { strategy.nearness(it) }.maxByOrNull { it.score } }
        }
    return found
        .filter { it.score > 0 }
        .sortedWith(compareByDescending<Nearness> { it.score }.thenBy { it.failed.size }.thenBy { it.strategy.name })
        .take(most)
}

private suspend fun OpenedFile.pdfNearness(strategies: List<Strategy>): List<Nearness> {
    val pages = pages()
    return strategies.mapNotNull { strategy ->
        if (strategy.recognise?.kind != FileKind.PDF) return@mapNotNull null
        strategy.nearness(strategy.pdfSheet(pages, file.name))
    }
}

private fun Strategy.nearness(sheet: PdfSheet): Nearness? {
    val recognise = recognise ?: return null
    val missing = recognise.columns.filter { it !in sheet.columns }
    return Nearness(this, missing, recognise.columns.size, emptyList(), failedConditions(sheet.rowsForRecognising()))
}

/**
 * Whether a scan's [sheet] has enough of what this strategy asks for that reading the scan again could make it one of its
 * files: no more than a third of it is missing, or one thing where that is more, and something is there.
 */
internal fun Strategy.couldFit(sheet: PdfSheet): Boolean {
    val near = nearness(sheet) ?: return false
    val asked = near.needed + (recognise?.conditions?.size ?: 0)
    val lacking = near.missing.size + near.failed.size
    return lacking == 0 || (lacking < asked && lacking <= maxOf(1, asked / REQUIREMENTS_PER_MISS))
}

private suspend fun OpenedFile.sqliteNearness(strategies: List<Strategy>): List<Nearness> {
    val tables = sqliteTables()
    return strategies.mapNotNull { strategy ->
        val recognise = strategy.recognise?.takeIf { it.kind == FileKind.SQLITE } ?: return@mapNotNull null
        val missing = recognise.tables.filter { it !in tables }
        Nearness(strategy, missing, recognise.tables.size, emptyList(), emptyList())
    }
}

/** A scan may still be a strategy's with one of each this many of its requirements unread. */
private const val REQUIREMENTS_PER_MISS = 3

/** From this score on, a new strategy starts from the nearest one rather than from a guess. */
private const val NEAR = 0.7

/** This strategy, also reading files that have [columns] besides its own. */
fun Strategy.allowingColumns(columns: List<String>): Strategy {
    val recognise = recognise ?: return this
    val added = columns.filter { it !in recognise.columns && it !in recognise.optional }
    return copy(recognise = recognise.copy(optional = recognise.optional + added))
}

/** A strategy to start from, and where it came from. */
class FirstStrategy(
    val strategy: Strategy,
    /** The name of the near strategy that its rules were copied from. */
    val copiedFrom: String?,
    /** What was guessed from the file's columns. Null for a copy, and for a file that has no table. */
    val guess: StrategyGuess?,
)

/**
 * A strategy to start from for a file that nothing reads, called [name]. A table's columns are the file's, and its date,
 * amount and description are guessed, with [currency] where no column names one. Where one of [strategies] is near, its
 * rules are taken instead. Throws as reading the file does.
 */
suspend fun OpenedFile.firstStrategy(
    name: String,
    strategies: List<Strategy>,
    currency: String?,
): FirstStrategy {
    val near = nearness(strategies, most = 1).firstOrNull()?.takeIf { it.score >= NEAR }
    val guess =
        when (kind) {
            FileKind.PDF, FileKind.SQLITE -> null
            else -> sheets().firstOrNull { sheet -> sheet.rows.isNotEmpty() }?.let { guessStrategy(it, name, currency) }
        }
    if (near == null) {
        return FirstStrategy(guess?.strategy ?: Strategy(name, recognise = Recognise(kind), rules = emptyList()), null, guess)
    }
    val theirs = checkNotNull(near.strategy.recognise)
    val columns = guess?.strategy?.recognise?.columns
    val copy =
        near.strategy.copy(
            name = name,
            recognise =
                theirs.copy(
                    columns = columns ?: theirs.columns,
                    optional = if (columns == null) theirs.optional else emptyList(),
                    conditions = theirs.conditions.filter { it !in near.failed },
                ),
        )
    return FirstStrategy(copy, near.strategy.name, null)
}
