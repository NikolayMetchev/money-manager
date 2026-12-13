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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.accountmapping.AccountMapping
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.isPdfStrategy
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.createCsvStrategy
import com.moneymanager.importengineapi.deleteAccountMapping
import com.moneymanager.importengineapi.updateCsvStrategy
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.screens.accountmapping.AccountMappingEditorDialog
import com.moneymanager.ui.screens.accountmapping.OnAccountMappingSaved
import com.moneymanager.ui.screens.csvstrategy.SelectSampleFileDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Clock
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
    val sampleData = rememberSampleData(csvImportId, csvImportRepository)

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
    val availableColumnNames = rememberAvailableColumnNames(previewer, importColumns, declaredColumns, existingStrategy)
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
    val sqlite = rememberSqliteSample(state, editKey, csvImportId, isEditMode, csvImportRepository)
    val csvColumns = rememberEditorColumns(state, existingStrategy, sqlite, pdfPreview, importColumns, declaredColumns)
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

    DetectColumns(state, isEditMode, csvColumns, rows)

    fun save() {
        if (!state.isValid) return
        state.isSaving = true
        state.errorMessage = null
        scope.launch {
            try {
                saveStrategy(state, existingStrategy, importEngine, onStrategyUpdated)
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
            EditorTabContent(
                state = state,
                csvColumns = csvColumns,
                rows = rows,
                pdfPreview = pdfPreview,
                isEditMode = isEditMode,
                existingAttributeTypes = existingAttributeTypes,
                accountMappings = strategyAccountMappings,
                accounts = accounts,
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
                currencyRepository = currencyRepository,
                sampleFile = sampleFile,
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
        ChooseSampleFile(
            state = state,
            existingStrategy = existingStrategy,
            isNew = !isEditMode,
            csvImportRepository = csvImportRepository,
            csvImportStrategyRepository = csvImportStrategyRepository,
            onSelected = { csvImportId = it },
            onDismiss = { choosingSample = false },
        )
    }

    // Edits the picked mapping, or adds one to this strategy.
    if (editingAccountMapping != null || (showAddAccountMappingDialog && strategyId != null)) {
        AccountMappingEditorDialog(
            existingMapping = editingAccountMapping,
            accountRepository = accountRepository,
            strategyId = strategyId,
            onDismiss = {
                editingAccountMapping = null
                showAddAccountMappingDialog = false
            },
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

/** Picks another sample file for the strategy being edited. */
@Composable
private fun ChooseSampleFile(
    state: CsvStrategyEditorState,
    existingStrategy: CsvImportStrategy?,
    isNew: Boolean,
    csvImportRepository: CsvImportReadRepository,
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    onSelected: (CsvImportId) -> Unit,
    onDismiss: () -> Unit,
) {
    // Matched as edited so far: a config the edits leave invalid is matched as saved. Built each time the picker
    // opens, as this leaves the composition when it closes.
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
        onDismiss()
    } else {
        SelectSampleFileDialog(
            strategy = edited,
            isNew = isNew,
            csvImportRepository = csvImportRepository,
            csvImportStrategyRepository = csvImportStrategyRepository,
            onSelected = {
                onDismiss()
                onSelected(it.id)
            },
            onDismiss = onDismiss,
        )
    }
}

/** Creates the edited strategy, or updates [existingStrategy] and reports a change to it. */
private suspend fun saveStrategy(
    state: CsvStrategyEditorState,
    existingStrategy: CsvImportStrategy?,
    importEngine: ImportEngine,
    onStrategyUpdated: (String) -> Unit,
) {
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
}
