package com.moneymanager.ui.screens.csvstrategy.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.csv.CsvParseResult
import com.moneymanager.csvimporter.previewSqliteQuery
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.FILE_NAME_COLUMN
import com.moneymanager.domain.model.csvstrategy.documentKind
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.ui.screens.csvstrategy.ColumnDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid

/** The rows the strategy's SQLite query gives on the imported file, re-run as the query is typed. */
@Composable
internal fun rememberSqliteSample(
    state: CsvStrategyEditorState,
    editKey: String,
    csvImportId: CsvImportId?,
    isEditMode: Boolean,
    csvImportRepository: CsvImportReadRepository,
): CsvParseResult? {
    var sqliteSample by remember(editKey) { mutableStateOf<CsvParseResult?>(null) }
    var sqliteColumnsSeeded by remember(editKey) { mutableStateOf(false) }
    LaunchedEffect(csvImportId, state.sqliteQuery) {
        sqliteSample = null
        val id = csvImportId
        val query = state.sqliteQuery
        if (id == null || query.isBlank()) return@LaunchedEffect
        delay(400.milliseconds)
        val snapshot = csvImportRepository.getSqliteFile(id) ?: return@LaunchedEffect
        try {
            val sample = previewSqliteQuery(snapshot.bytes, query)
            sqliteSample = sample
            if (!isEditMode && !sqliteColumnsSeeded) {
                state.identificationColumns = sample.headers.toSet()
                sqliteColumnsSeeded = true
            }
            state.errorMessage = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IllegalArgumentException) {
            state.errorMessage = failure.message
        }
    }
    return sqliteSample
}

/** Guesses what the file's columns hold: every mapping of a new strategy, and a newly picked description's fallbacks. */
@Composable
internal fun DetectColumns(
    state: CsvStrategyEditorState,
    isEditMode: Boolean,
    csvColumns: List<CsvColumn>,
    rows: List<CsvRow>,
) {
    val firstRow = rows.firstOrNull()

    // Auto-detect columns on first load (create mode only).
    LaunchedEffect(csvColumns, firstRow) {
        if (!isEditMode) {
            val sampleValues =
                firstRow?.let { row ->
                    csvColumns.associate { col -> col.columnIndex to row.values.getOrNull(col.columnIndex).orEmpty() }
                }
            if (state.dateColumnName == null) {
                state.dateColumnName = ColumnDetector.suggestDateColumn(csvColumns, sampleValues)
            }
            if (state.timeColumnName == null) {
                state.timeColumnName = ColumnDetector.suggestTimeColumn(csvColumns, sampleValues)
            }
            if (state.descriptionColumnName == null) {
                state.descriptionColumnName = ColumnDetector.suggestDescriptionColumn(csvColumns)
            }
            if (state.amountColumnName == null) {
                state.amountColumnName = ColumnDetector.suggestAmountColumn(csvColumns, sampleValues)
            }
            if (state.rules.isEmpty()) {
                // The common bank-export shape: a signed amount (positive = money in), and a payee column with
                // its own fallbacks naming the target account.
                val direction =
                    state.amountColumnName?.let {
                        StrategyRule(
                            conditions = listOf(Condition(it, ConditionOp.POSITIVE)),
                            actions = listOf(RuleAction.SetDirection(true)),
                        )
                    }
                val target =
                    ColumnDetector.suggestPayeeColumn(csvColumns)?.let { payee ->
                        val fallbacks = if (rows.isEmpty()) emptyList() else ColumnDetector.suggestFallbackColumns(payee, csvColumns, rows)
                        val naming = AccountNaming(value = ValueExpr(listOf(payee) + fallbacks))
                        StrategyRule(actions = listOf(RuleAction.Account(AccountSide.TARGET, naming)))
                    }
                state.rules = listOfNotNull(direction, target)
            }
            if (state.currencyColumnName == null) {
                state.currencyColumnName = ColumnDetector.suggestCurrencyColumn(csvColumns, sampleValues)
                if (state.currencyColumnName != null) {
                    state.currencyMode = CurrencyMode.FROM_COLUMN
                }
            }
        }
    }

    // Auto-detect fallback columns when the description column changes.
    LaunchedEffect(state.descriptionColumnName, rows) {
        val primaryColumn = state.descriptionColumnName
        if (primaryColumn != null && primaryColumn != state.initialDescriptionColumnName && rows.isNotEmpty()) {
            state.descriptionFallbackColumns =
                ColumnDetector.suggestFallbackColumns(primaryColumn = primaryColumn, columns = csvColumns, rows = rows)
        }
    }
}

/** The chosen sample file as last fully loaded; null until the first load finishes. */
@Composable
internal fun rememberSampleData(
    csvImportId: CsvImportId?,
    csvImportRepository: CsvImportReadRepository,
): SampleData? {
    var sampleData by remember { mutableStateOf<SampleData?>(null) }
    LaunchedEffect(csvImportId) {
        val id = csvImportId
        val import = id?.let { csvImportRepository.getImport(it).first() }
        sampleData =
            if (id == null || import == null) {
                SampleData.NONE
            } else {
                SampleData(
                    import = import,
                    rows = csvImportRepository.getImportRows(id, limit = import.rowCount, offset = 0),
                    pdfLines = csvImportRepository.getPdfLines(id).orEmpty(),
                )
            }
    }
    return sampleData
}

/**
 * The columns the strategy declares count as much as the sample's (a sample may be an older export, or there may be
 * none), and so do the columns its rules set (a file without them still has them once the rules have run) and every
 * record's file name.
 */
@Composable
internal fun rememberAvailableColumnNames(
    previewer: PdfLinesPreviewer?,
    importColumns: List<CsvColumn>,
    declaredColumns: List<String>,
    existingStrategy: CsvImportStrategy?,
): Set<String> =
    remember(previewer, importColumns, existingStrategy) {
        val sampleColumns =
            previewer
                ?.preview(
                    existingStrategy
                        ?.config
                        ?.pdfLines
                        ?.rules
                        .orEmpty(),
                )?.columns ?: importColumns
        sampleColumns.map { it.originalName }.toSet() + declaredColumns + FILE_NAME_COLUMN +
            existingStrategy?.config?.ruleColumns().orEmpty()
    }

/** The columns on offer: the sample's, then those the strategy declares that it lacks. */
@Composable
internal fun rememberEditorColumns(
    state: CsvStrategyEditorState,
    existingStrategy: CsvImportStrategy?,
    sqlite: CsvParseResult?,
    pdfPreview: PdfLinesPreview?,
    importColumns: List<CsvColumn>,
    declaredColumns: List<String>,
): List<CsvColumn> {
    // The columns the strategy declares as edited so far (its line rules' columns change as they do), after those it
    // declared when loaded, so a column unticked from the identification columns stays on offer.
    val liveDeclaredNames =
        strategyColumnNames(
            identificationColumns = state.identificationColumns,
            optionalColumns = state.optionalColumns,
            pdfLineRules = state.pdfLineRules,
            documentKind = existingStrategy?.documentKind(),
        )
    return remember(sqlite, pdfPreview, importColumns, declaredColumns, liveDeclaredNames) {
        val sampleColumns =
            sqlite?.headers?.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) } ?: pdfPreview?.columns
                ?: importColumns
        withDeclaredColumns(sampleColumns, (declaredColumns + liveDeclaredNames).distinct() - FILE_NAME_COLUMN)
    }
}
