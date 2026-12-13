package com.moneymanager.ui.screens.csv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.csvimporter.restageForStrategy
import com.moneymanager.csvimporter.selectForCsv
import com.moneymanager.csvimporter.selectForImport
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.SqliteRowRef
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.model.csv.SqliteImportFile
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.importFileKind
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import kotlinx.coroutines.launch

/** A PDF import's text lines and original file, beside the rows its strategy assembled. */
internal data class PdfImportContent(
    val lines: List<PdfTextLine>? = null,
    /** Null too for a payslip typed in by hand, which has no file to show. */
    val file: ByteArray? = null,
    val typedByHand: Boolean = false,
)

@Composable
internal fun rememberPdfImportContent(
    importId: CsvImportId,
    import: CsvImport?,
    csvImportRepository: CsvImportReadRepository,
): PdfImportContent {
    var content by remember(importId) { mutableStateOf(PdfImportContent()) }
    // Restaging (after the strategy's line rules change) re-emits the import too.
    LaunchedEffect(import) {
        content =
            if (import == null) {
                PdfImportContent()
            } else {
                PdfImportContent(
                    lines = csvImportRepository.getPdfLines(importId),
                    file = csvImportRepository.getPdfFile(importId)?.takeIf { it.isNotEmpty() },
                    typedByHand = csvImportRepository.isPdfTypedByHand(importId),
                )
            }
    }
    return content
}

/** A SQLite import's stored database, and the rows of it [scrollToRowIndex] was read from. */
internal data class SqliteImportContent(
    val file: SqliteImportFile? = null,
    val refs: List<SqliteRowRef> = emptyList(),
)

@Composable
internal fun rememberSqliteImportContent(
    importId: CsvImportId,
    import: CsvImport?,
    scrollToRowIndex: Long?,
    csvImportRepository: CsvImportReadRepository,
): SqliteImportContent {
    var content by remember(importId, scrollToRowIndex) { mutableStateOf(SqliteImportContent()) }
    LaunchedEffect(importId, import?.fileChecksum, scrollToRowIndex) {
        if (importFileKind(import?.originalFileName.orEmpty()) == ImportFileKind.SQLITE) {
            content =
                SqliteImportContent(
                    file = csvImportRepository.getSqliteFile(importId),
                    refs = scrollToRowIndex?.let { csvImportRepository.getSqliteRefs(importId, it) }.orEmpty(),
                )
        }
    }
    return content
}

/** Whether a strategy selects this import; [onSqliteError] hears why a SQLite strategy's query can't run. */
@Composable
internal fun rememberHasMatchingStrategy(
    import: CsvImport?,
    strategies: List<CsvImportStrategy>,
    rows: List<CsvRow>,
    showApplyStrategyDialog: Boolean,
    csvImportRepository: CsvImportReadRepository,
    importEngine: ImportEngine,
    onSqliteError: (String?) -> Unit,
): Boolean {
    var hasMatchingStrategy by remember { mutableStateOf(false) }
    // Re-runs when the import, the strategies list, or the loaded rows change.
    LaunchedEffect(import, strategies, rows, showApplyStrategyDialog) {
        import?.let { csvImport ->
            val matchingStrategy =
                if (importFileKind(csvImport.originalFileName) == ImportFileKind.SQLITE) {
                    if (showApplyStrategyDialog) return@LaunchedEffect
                    try {
                        onSqliteError(null)
                        strategies.selectForImport(csvImport, csvImportRepository)?.also {
                            restageForStrategy(csvImport, it, csvImportRepository, importEngine)
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: IllegalArgumentException) {
                        onSqliteError(failure.message)
                        null
                    }
                } else {
                    strategies.selectForCsv(csvImport.originalFileName, csvImport.columns, rows)
                }
            hasMatchingStrategy = matchingStrategy != null
        }
    }
    return hasMatchingStrategy
}

/** Every row of the file, reloaded whenever the import changes or [refreshTrigger] does; true while loading. */
@Composable
internal fun rememberImportRows(
    importId: CsvImportId,
    import: CsvImport?,
    refreshTrigger: Int,
    csvImportRepository: CsvImportReadRepository,
): Pair<List<CsvRow>, Boolean> {
    val scope = rememberSchemaAwareCoroutineScope()
    var rows by remember { mutableStateOf<List<CsvRow>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    LaunchedEffect(import, refreshTrigger) {
        scope
            .launch {
                if (import == null) {
                    rows = emptyList()
                    isLoading = false
                    return@launch
                }

                try {
                    isLoading = true
                    // Load all rows - the actual row count is stored in the import metadata
                    rows = csvImportRepository.getImportRows(importId, limit = import.rowCount, offset = 0)
                } finally {
                    isLoading = false
                }
            }.join()
    }
    return rows to isLoading
}
