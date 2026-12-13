package com.moneymanager.ui.screens.csvstrategy.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.csv.CsvParseResult
import com.moneymanager.csvimporter.previewSqliteQuery
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.accountmapping.AccountMapping
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.FILE_NAME_COLUMN
import com.moneymanager.domain.model.csvstrategy.documentKind
import com.moneymanager.domain.model.csvstrategy.isPdfStrategy
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.importengineapi.createCsvStrategy
import com.moneymanager.importengineapi.deleteAccountMapping
import com.moneymanager.importengineapi.updateCsvStrategy
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.screens.accountmapping.AccountMappingEditorDialog
import com.moneymanager.ui.screens.accountmapping.OnAccountMappingSaved
import com.moneymanager.ui.screens.csvstrategy.ColumnDetector
import com.moneymanager.ui.screens.csvstrategy.SelectSampleFileDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Full-screen editor for creating or editing a CSV import strategy.
 *
 * Loads the existing strategy when [strategyId] is non-null, then presents a tabbed form. Saving builds the strategy
 * via [buildStrategyFromEditorState] and navigates back.
 *
 * A sample file is optional: the column dropdowns offer the columns the strategy itself declares
 * ([strategyColumnNames]), and only the fields that read a sample's values (format auto-detect, "Sample:" hints, the
 * PDF line preview, a SQLite query's columns) offer to choose one ([SampleFileButton]). [sampleImportId] is the one the
 * editor starts with: the import a new strategy is being created from.
 *
 * Over a PDF sample the editor edits a PDF strategy: its line rules run over the import's stored lines as they
 * change, and the rows they assemble are the columns and sample rows every tab reads.
 */
@Composable
fun CsvStrategyEditorScreen(
    strategyId: CsvImportStrategyId?,
    sampleImportId: CsvImportId?,
    csvImportRepository: CsvImportReadRepository,
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    accountMappingRepository: AccountMappingReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    currencyRepository: CurrencyReadRepository,
    attributeTypeRepository: AttributeTypeReadRepository,
    personRepository: PersonReadRepository,
    onBack: () -> Unit,
    onStrategyUpdated: (String) -> Unit = {},
    onAccountMappingSaved: OnAccountMappingSaved = { _, _, _ -> },
) {
    val isEditMode = strategyId != null
    val importEngine = LocalImportEngine.current
    val scope = rememberSchemaAwareCoroutineScope()

    // The chosen sample file, and what was read from it. A new sample replaces the old one only once it is fully
    // loaded, so the form (and its unsaved edits) stays composed while it loads.
    var csvImportId by remember { mutableStateOf(sampleImportId) }
    var choosingSample by remember { mutableStateOf(false) }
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

    // Repository flows are collected via the schema-aware helper so database schema errors are
    // reported globally instead of cancelling the effect.
    val existingAttributeTypes by attributeTypeRepository.getAll().collectAsStateWithSchemaErrorHandling(emptyList())

    // Wrap the strategy in a load state so "still loading" is distinct from "loaded but missing"
    // (a deleted/invalid id), which is rendered as a terminal error rather than an infinite spinner.
    val strategyFlow =
        remember(strategyId) {
            (strategyId?.let { csvImportStrategyRepository.getStrategyById(it) } ?: flowOf(null))
                .map<CsvImportStrategy?, StrategyLoad> { StrategyLoad.Loaded(it) }
        }
    val strategyLoad by strategyFlow.collectAsStateWithSchemaErrorHandling(
        if (isEditMode) StrategyLoad.Loading else StrategyLoad.Loaded(null),
    )
    val existingStrategy = (strategyLoad as? StrategyLoad.Loaded)?.strategy
    val strategyLoaded = strategyLoad is StrategyLoad.Loaded

    // Account mappings scoped to THIS strategy (edit mode only); global mappings are edited elsewhere.
    val accounts by accountRepository.getAllAccounts().collectAsStateWithSchemaErrorHandling(emptyList())
    val strategyAccountMappings by
        remember(strategyId) {
            accountMappingRepository.getAllMappings().map { list -> list.filter { it.strategyId == strategyId } }
        }.collectAsStateWithSchemaErrorHandling(emptyList())
    var editingAccountMapping by remember { mutableStateOf<AccountMapping?>(null) }
    var showAddAccountMappingDialog by remember { mutableStateOf(false) }

    val loadedSample = sampleData
    if (loadedSample == null || !strategyLoaded) {
        EditorPlaceholder(isEditMode = isEditMode, onBack = onBack) {
            CircularProgressIndicator()
        }
        return
    }

    if (isEditMode && existingStrategy == null) {
        EditorPlaceholder(isEditMode = true, onBack = onBack) {
            Text("Strategy not found.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    val previewer =
        remember(loadedSample) { loadedSample.pdfLines.takeIf { it.isNotEmpty() }?.let(::PdfLinesPreviewer) }
    val importColumns = loadedSample.import?.columns.orEmpty()
    val declaredColumns = remember(existingStrategy) { existingStrategy?.let(::strategyColumnNames).orEmpty() }
    // The columns the strategy declares count as much as the sample's (a sample may be an older export, or there may be
    // none), and so do the columns its rules set (a file without them still has them once the rules have run) and every
    // record's file name.
    val availableColumnNames =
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
    // Keyed on the sample a new strategy started from, never on the current one, so choosing another sample keeps edits.
    val editKey = strategyId?.toString() ?: "create:${sampleImportId?.toString() ?: "external"}"
    val state =
        rememberCsvStrategyEditorState(
            editKey,
            existingStrategy,
            availableColumnNames,
            pdf = previewer != null || existingStrategy?.isPdfStrategy() == true,
        )
    val pdfPreview = previewer?.let { remember(it, state.pdfLineRules) { it.preview(state.pdfLineRules.orEmpty()) } }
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
    val sqlite = sqliteSample
    // The columns the strategy declares as edited so far (its line rules' columns change as they do), after those it
    // declared when loaded, so a column unticked from the identification columns stays on offer.
    val liveDeclaredNames =
        strategyColumnNames(
            identificationColumns = state.identificationColumns,
            optionalColumns = state.optionalColumns,
            pdfLineRules = state.pdfLineRules,
            documentKind = existingStrategy?.documentKind(),
        )
    val csvColumns =
        remember(sqlite, pdfPreview, importColumns, declaredColumns, liveDeclaredNames) {
            val sampleColumns =
                sqlite?.headers?.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) } ?: pdfPreview?.columns
                    ?: importColumns
            withDeclaredColumns(sampleColumns, (declaredColumns + liveDeclaredNames).distinct() - FILE_NAME_COLUMN)
        }
    val rows =
        remember(sqlite, pdfPreview, loadedSample) {
            sqlite?.rows?.mapIndexed { i, row -> CsvRow(i + 1L, row) } ?: pdfPreview?.rows
                ?: loadedSample.rows
        }
    val sampleFile =
        SampleFileControl(
            fileName = loadedSample.import?.originalFileName,
            onChoose = { choosingSample = true },
            onClear = { csvImportId = null },
        )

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

    fun save() {
        if (!state.isValid) return
        state.isSaving = true
        state.errorMessage = null
        scope.launch {
            try {
                val now = Clock.System.now()
                val strategy =
                    buildStrategyFromEditorState(
                        state = state,
                        id = existingStrategy?.id ?: CsvImportStrategyId(Uuid.random()),
                        createdAt = existingStrategy?.createdAt ?: now,
                        updatedAt = now,
                    )
                if (existingStrategy != null) {
                    importEngine.updateCsvStrategy(strategy)
                    if (strategy.copy(updatedAt = existingStrategy.updatedAt) != existingStrategy) {
                        onStrategyUpdated(strategy.name)
                    }
                } else {
                    importEngine.createCsvStrategy(strategy)
                }
                onBack()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                val action = if (isEditMode) "save" else "create"
                state.errorMessage = "Failed to $action strategy: ${expected.message}"
                state.isSaving = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        EditorHeader(
            isEditMode = isEditMode,
            saveEnabled = state.isValid && !state.isSaving,
            isSaving = state.isSaving,
            onBack = { if (!state.isSaving) onBack() },
            onSave = { save() },
        )
        PrimaryTabRow(selectedTabIndex = state.selectedTab.ordinal) {
            EditorTab.entries.forEach { tab ->
                Tab(
                    selected = state.selectedTab == tab,
                    onClick = { state.selectedTab = tab },
                    text = { Text(if (state.tabHasError(tab)) "${tab.title} •" else tab.title) },
                )
            }
        }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
        ) {
            when (state.selectedTab) {
                EditorTab.GENERAL -> {
                    GeneralTab(
                        state = state,
                        csvColumns = csvColumns,
                        rows = rows,
                        firstRow = firstRow,
                        enabled = !state.isSaving,
                        sampleFile = sampleFile,
                    )
                }

                EditorTab.ACCOUNTS -> {
                    AccountsTab(
                        state = state,
                        enabled = !state.isSaving,
                        accountRepository = accountRepository,
                        categoryRepository = categoryRepository,
                        personRepository = personRepository,
                    )
                }

                EditorTab.AMOUNT_DATE -> {
                    AmountDateTab(
                        state = state,
                        csvColumns = csvColumns,
                        rows = rows,
                        firstRow = firstRow,
                        enabled = !state.isSaving,
                        currencyRepository = currencyRepository,
                        sampleFile = sampleFile,
                    )
                }

                EditorTab.RULES -> {
                    RulesTab(
                        state = state,
                        csvColumns = csvColumns,
                        firstRow = firstRow,
                        enabled = !state.isSaving,
                        pdfPreview = pdfPreview,
                        sampleFile = sampleFile,
                    )
                }

                EditorTab.ADVANCED -> {
                    AdvancedTab(
                        state = state,
                        csvColumns = csvColumns,
                        firstRow = firstRow,
                        enabled = !state.isSaving,
                        existingAttributeTypes = existingAttributeTypes,
                        isEditMode = isEditMode,
                        accountMappings = strategyAccountMappings,
                        accounts = accounts,
                        onEditAccountMapping = { editingAccountMapping = it },
                        onDeleteAccountMapping = { mapping ->
                            scope.launch {
                                try {
                                    importEngine.deleteAccountMapping(mapping.id)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (expected: Exception) {
                                    state.errorMessage = "Failed to delete account mapping: ${expected.message}"
                                }
                            }
                        },
                        onAddAccountMapping = { showAddAccountMappingDialog = true },
                    )
                }
            }

            state.errorMessage?.let {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    if (choosingSample) {
        // Matched as edited so far: a config the edits leave invalid is matched as saved. Built each time the picker
        // opens, as this block leaves the composition when it closes.
        val edited =
            remember {
                runCatching {
                    buildStrategyFromEditorState(
                        state = state,
                        id = existingStrategy?.id ?: CsvImportStrategyId(Uuid.random()),
                        createdAt = existingStrategy?.createdAt ?: Instant.DISTANT_PAST,
                        updatedAt = existingStrategy?.updatedAt ?: Instant.DISTANT_PAST,
                    )
                }.getOrNull() ?: existingStrategy
            }
        if (edited == null) {
            choosingSample = false
        } else {
            SelectSampleFileDialog(
                strategy = edited,
                isNew = !isEditMode,
                csvImportRepository = csvImportRepository,
                csvImportStrategyRepository = csvImportStrategyRepository,
                onSelected = {
                    choosingSample = false
                    csvImportId = it.id
                },
                onDismiss = { choosingSample = false },
            )
        }
    }

    editingAccountMapping?.let { mapping ->
        AccountMappingEditorDialog(
            existingMapping = mapping,
            accountRepository = accountRepository,
            strategyId = strategyId,
            onDismiss = { editingAccountMapping = null },
            csvColumns = csvColumns,
            sampleRows = rows,
            categoryRepository = categoryRepository,
            personRepository = personRepository,
            onSaved = onAccountMappingSaved,
        )
    }

    if (showAddAccountMappingDialog && strategyId != null) {
        AccountMappingEditorDialog(
            existingMapping = null,
            accountRepository = accountRepository,
            strategyId = strategyId,
            onDismiss = { showAddAccountMappingDialog = false },
            csvColumns = csvColumns,
            sampleRows = rows,
            categoryRepository = categoryRepository,
            personRepository = personRepository,
            onSaved = onAccountMappingSaved,
        )
    }
}

/**
 * Screen header: back, title, and the save action.
 */
@Composable
private fun EditorHeader(
    isEditMode: Boolean,
    saveEnabled: Boolean,
    isSaving: Boolean,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack, enabled = !isSaving) { Text("← Back") }
        Text(
            if (isEditMode) "Edit Import Strategy" else "Create Import Strategy",
            style = MaterialTheme.typography.titleMedium,
        )
        TextButton(onClick = onSave, enabled = saveEnabled) {
            if (isSaving) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = 8.dp),
                    strokeWidth = 2.dp,
                )
            }
            Text(if (isEditMode) "Save" else "Create")
        }
    }
}

/**
 * Header plus a centered [content] slot, used for the loading and "not found" states.
 */
@Composable
private fun EditorPlaceholder(
    isEditMode: Boolean,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        EditorHeader(
            isEditMode = isEditMode,
            saveEnabled = false,
            isSaving = false,
            onBack = onBack,
            onSave = {},
        )
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

/**
 * Load state for the edited strategy: distinguishes "still loading" from "loaded" (where the
 * strategy may be null if the id no longer resolves).
 */
private sealed interface StrategyLoad {
    data object Loading : StrategyLoad

    data class Loaded(
        val strategy: CsvImportStrategy?,
    ) : StrategyLoad
}
