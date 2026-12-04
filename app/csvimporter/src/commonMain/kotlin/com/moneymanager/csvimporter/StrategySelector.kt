package com.moneymanager.csvimporter

import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.importFileKind
import com.moneymanager.domain.model.rules.ColumnRecord
import com.moneymanager.domain.model.rules.RuleEvaluator
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.regex.compileRegex
import kotlin.uuid.Uuid

/** Number of leading rows sampled when content-scoring a file against a strategy. */
const val STRATEGY_CONTENT_SAMPLE_SIZE = 50

/**
 * Ranks a scored strategy `(strategy, contentScore)`: highest score first, ties broken
 * deterministically by name then id.
 */
val byContentScoreThenNameThenId: Comparator<Pair<CsvImportStrategy, Int>> =
    compareByDescending<Pair<CsvImportStrategy, Int>> { it.second }
        .thenBy { it.first.name }
        .thenBy { it.first.id.toString() }

/**
 * Counts sampled rows with a value matching any of this strategy's
 * [CsvStrategyConfig.contentMatchRules] (any of them holding counts the row). A strategy with no
 * content rules scores 0.
 */
fun CsvImportStrategy.contentScore(
    sample: List<CsvRow>,
    columnIndexByName: Map<String, Int>,
): Int {
    if (config.contentMatchRules.isEmpty()) return 0
    val rules = RuleEvaluator()
    return sample.count { row ->
        val record = ColumnRecord(row.values, columnIndexByName)
        rules.firstMatching(config.contentMatchRules, record) != null
    }
}

/**
 * Picks the strategy for a staged CSV file. Column matching alone cannot distinguish sources whose
 * exports share one column set (e.g. crypto.com's card_/fiat_/crypto_ files), so candidates that
 * pass the exact column match are ranked by stronger signals:
 *
 * 1. **Filename**: candidates whose [CsvStrategyConfig.fileNamePattern] matches [fileName] win
 *    outright (the export's own name is authoritative; content rules exist for renamed files).
 *    Among several, the best content score (then name, then id) breaks the tie.
 * 2. **Content**: candidates are scored via [contentScore] over the first
 *    [STRATEGY_CONTENT_SAMPLE_SIZE] of [rows]; only scores covering at least half the sample count.
 *    The threshold keeps a file that merely *contains* a few matching rows (e.g. crypto.com's
 *    crypto_ file carrying the odd viban_purchase) from being misrouted — such files are skipped.
 *    With [wholeDocument] (a PDF's lines, where a statement names its issuer on one line of hundreds, or
 *    a QIF or OFX file, whose fixed columns say nothing of the bank and whose rows may each look like another's)
 *    every row is scored and one matching row is enough.
 * 3. **Fallback**: a candidate carrying no signals at all (no content rules, no filename pattern)
 *    matches on columns alone — the pre-existing behavior for single-strategy column sets.
 *
 * Returns null when nothing matches; bulk import reports such files as skipped rather than
 * importing them with the wrong strategy.
 */
fun List<CsvImportStrategy>.selectForCsv(
    fileName: String,
    columns: List<CsvColumn>,
    rows: List<CsvRow>,
    wholeDocument: Boolean = false,
): CsvImportStrategy? {
    val headings = columns.map { it.originalName }.toSet()
    // Exact column match first (the strict, unchanged behaviour). Only when nothing matches exactly,
    // fall back to a tolerant match for a file that is missing optional columns a later export added
    // (e.g. crypto.com's card/fiat exports gained a "Transaction Hash" column, so older files have one
    // fewer): the file's columns must all still be known to the strategy (a subset of its identification and
    // optional columns). The filename/content ranking below then disambiguates as usual, so a genuinely different
    // file (disjoint or extra columns) still resolves to null rather than being misrouted.
    val eligible = filter { it.supportsFile(fileName) }
    val candidates =
        eligible
            .filter { it.matchesColumns(headings) }
            .ifEmpty {
                if (headings.isEmpty()) {
                    emptyList()
                } else {
                    eligible.filter {
                        (it.config.identificationColumns + it.config.optionalColumns).containsAll(
                            headings,
                        )
                    }
                }
            }
    if (candidates.isEmpty()) return null

    val indexByName = columns.associate { it.originalName to it.columnIndex }
    val sample = if (wholeDocument) rows else rows.take(STRATEGY_CONTENT_SAMPLE_SIZE)

    val fileNameMatches = candidates.filter { it.matchesFileName(fileName) }
    if (fileNameMatches.isNotEmpty()) {
        return fileNameMatches
            .map { it to it.contentScore(sample, indexByName) }
            .minWithOrNull(byContentScoreThenNameThenId)
            ?.first
    }

    val minScore = if (wholeDocument) 1 else maxOf(1, (sample.size + 1) / 2)
    val contentMatch =
        candidates
            .map { it to it.contentScore(sample, indexByName) }
            .filter { it.second >= minScore }
            .minWithOrNull(byContentScoreThenNameThenId)
    if (contentMatch != null) return contentMatch.first

    return candidates
        .filter { it.config.contentMatchRules.isEmpty() && it.config.fileNamePattern.isNullOrBlank() }
        .minWithOrNull(compareBy({ it.name }, { it.id.toString() }))
}

/** SQLite snapshots can only be applied with a shadow strategy for their file format. */
fun CsvImportStrategy.supportsFile(fileName: String): Boolean =
    if (importFileKind(fileName) == ImportFileKind.SQLITE) {
        config.sqliteQuery != null && (config.fileNamePattern.isNullOrBlank() || matchesFileName(fileName))
    } else {
        config.sqliteQuery == null
    }

private fun CsvImportStrategy.matchesFileName(fileName: String): Boolean {
    val pattern = config.fileNamePattern?.takeIf { it.isNotBlank() } ?: return false
    // A malformed user-entered pattern must not break selection for every other strategy.
    return runCatching { compileRegex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(fileName) }
        .getOrDefault(false)
}

/**
 * Picks the strategy for the staged [csvImport] (see [selectForCsv]), reading what it needs from
 * [csvImportRepository]. A PDF import is matched on its text lines, whatever rows a strategy has staged from
 * them since, so it can match again (and differently) once its strategies change. A QIF or OFX import is
 * matched on all its rows, as a whole document.
 */
suspend fun List<CsvImportStrategy>.selectForImport(
    csvImport: CsvImport,
    csvImportRepository: CsvImportReadRepository,
): CsvImportStrategy? {
    if (importFileKind(csvImport.originalFileName) == ImportFileKind.SQLITE) {
        val file = csvImportRepository.getSqliteFile(csvImport.id) ?: return null
        singleOrNull {
            it.config.sqliteQuery != null && it.config.sqliteQuery == file.stagedQuery &&
                it.supportsFile(csvImport.originalFileName)
        }?.let { return it }
        return readSqliteImport(csvImport.originalFileName, file.bytes, this, headersOnly = true).strategy
    }
    val pdfLines = csvImportRepository.getPdfLines(csvImport.id)
    if (pdfLines != null) return selectForPdf(csvImport.originalFileName, pdfLines)
    if (importFileKind(csvImport.originalFileName)?.isDocument == true) {
        val rows = csvImportRepository.getImportRows(csvImport.id, limit = maxOf(csvImport.rowCount, 1), offset = 0)
        return selectForCsv(csvImport.originalFileName, csvImport.columns, rows, wholeDocument = true)
    }
    val sampleRows = csvImportRepository.getImportRows(csvImport.id, limit = STRATEGY_CONTENT_SAMPLE_SIZE, offset = 0)
    return selectForCsv(csvImport.originalFileName, csvImport.columns, sampleRows)
}

internal fun List<CsvImportStrategy>.selectForPdf(
    fileName: String,
    lines: List<PdfTextLine>,
): CsvImportStrategy? {
    val staged = PdfRowAssembler.rawLines(lines)
    val columns = staged.headers.mapIndexed { index, name -> CsvColumn(CsvColumnId(Uuid.random()), index, name) }
    val rows = staged.rows.mapIndexed { index, values -> CsvRow(index + 1L, values) }
    return selectForCsv(fileName, columns, rows, wholeDocument = true)
}
