@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.screens.apistrategy

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import com.moneymanager.apiimport.API_SESSIONS_ARCHIVE_IMPORT_TASK_KEY
import com.moneymanager.apiimport.ApiImportService
import com.moneymanager.apiimport.apiImportTaskKey
import com.moneymanager.apiimport.filterCredentialsByStrategy
import com.moneymanager.apiimport.splitSessionsByImportState
import com.moneymanager.apiimport.startApiSessionsArchiveImport
import com.moneymanager.apiimporter.ApiImportReads
import com.moneymanager.compose.filepicker.rememberFilePicker
import com.moneymanager.compose.filepicker.rememberFileSaver
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.csvimporter.Reimports
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.ApiSession
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.repository.AccountAttributeReadRepository
import com.moneymanager.domain.repository.AccountMappingReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.ApiImportStrategyReadRepository
import com.moneymanager.domain.repository.ApiSessionReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.ImportRecordReadRepository
import com.moneymanager.domain.repository.ImportTimelineReadRepository
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.tasks.Progress
import com.moneymanager.tasks.TaskState
import com.moneymanager.tasks.isRunning
import com.moneymanager.ui.foundation.LocalCredentialVault
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.foundation.rememberPersistedState
import com.moneymanager.ui.tasks.LocalTaskManager
import com.moneymanager.ui.util.ExposedDropdownMenu
import com.moneymanager.ui.util.setPlainText
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

@Composable
fun ApiSessionsScreen(
    apiSessionRepository: ApiSessionReadRepository,
    importTimelineRepository: ImportTimelineReadRepository,
    apiImportStrategyRepository: ApiImportStrategyReadRepository,
    accountAttributeRepository: AccountAttributeReadRepository,
    accountRepository: AccountReadRepository,
    currencyRepository: CurrencyReadRepository,
    cryptoRepository: CryptoReadRepository,
    importRecordRepository: ImportRecordReadRepository,
    accountMappingRepository: AccountMappingReadRepository,
    maintenance: Maintenance,
    deviceId: DeviceId,
    apiImportService: ApiImportService,
    reimports: Reimports,
    onAddCredentialClick: () -> Unit = {},
    onApiStrategiesClick: () -> Unit = {},
    onSessionClick: (ApiSession) -> Unit = {},
    onTransactionsImported: () -> Unit = {},
) {
    val importEngine = LocalImportEngine.current
    val vault = LocalCredentialVault.current
    val vaultState by vault.state.collectAsState()
    val vaultBundle = (vaultState as? VaultState.Unlocked)?.bundle
    val scope = rememberSchemaAwareCoroutineScope()
    val taskManager = LocalTaskManager.current
    val tasks by taskManager.tasks.collectAsState()
    val clipboard = LocalClipboard.current
    val dateRangeBySession by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyMap()) {
        importTimelineRepository.getApiSessionDateRanges().map { ranges -> ranges.associateBy { it.fileId } }
    }

    var selectedStrategyId by rememberPersistedState<ApiImportStrategyId?>(
        "apiSessions.strategy",
        ApiImportStrategyId.serializer().nullable,
    ) {
        null
    }
    var selectedTab by rememberPersistedState("apiSessions.tab", Int.serializer()) { 0 }

    val currentOnTransactionsImported by rememberUpdatedState(onTransactionsImported)
    val controller =
        remember(apiImportService, apiSessionRepository, apiImportStrategyRepository, deviceId, taskManager, vault) {
            SessionsController(
                apiImportService,
                apiSessionRepository,
                apiImportStrategyRepository,
                deviceId,
                taskManager,
                vault,
                scope,
            ) { currentOnTransactionsImported() }
        }
    val snapshot = controller.snapshot
    val isLoading = controller.isLoading
    // A saved strategy may have been deleted since, which would filter to an empty list under "All strategies".
    LaunchedEffect(snapshot.strategies, isLoading) {
        if (!isLoading && selectedStrategyId != null && snapshot.strategies.none { it.id == selectedStrategyId }) selectedStrategyId = null
    }
    val apiReads =
        ApiImportReads(
            apiSessionRepository = apiSessionRepository,
            accountRepository = accountRepository,
            accountAttributeRepository = accountAttributeRepository,
            currencyRepository = currencyRepository,
            cryptoRepository = cryptoRepository,
            importRecordRepository = importRecordRepository,
            accountMappingRepository = accountMappingRepository,
            transactionRepository = apiImportService.transactionRepository,
        )

    val isImporting: (ApiSessionId) -> Boolean = { sessionId ->
        tasks.isRunning(apiImportTaskKey(sessionId)) || sessionId in controller.preparingImportSessions
    }

    val exportSaver = rememberFileSaver(onResult = {})
    val importPicker =
        rememberFilePicker(
            mimeTypes = listOf("application/json"),
            onResult = { result ->
                if (result != null) {
                    controller.archiveMessage = null
                    taskManager.startApiSessionsArchiveImport(
                        result.content,
                        deviceId,
                        apiSessionRepository,
                        apiImportStrategyRepository,
                        importEngine,
                    ) { summary ->
                        controller.archiveMessage = summary
                        controller.refresh()
                    }
                }
            },
        )

    LaunchedEffect(controller) { controller.refresh() }
    EnsureApiConnectionRows(
        apiImportService = apiImportService,
        strategies = snapshot.strategies,
        credentialRows = snapshot.credentials,
        onCreated = { controller.refresh() },
    )

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
    ) {
        ApiSessionsHeader(
            controller = controller,
            apiSessionRepository = apiSessionRepository,
            apiImportStrategyRepository = apiImportStrategyRepository,
            scope = scope,
            archiveImportRunning = tasks.isRunning(API_SESSIONS_ARCHIVE_IMPORT_TASK_KEY),
            onExportArchive = { exportSaver.launch("api-sessions.json", it) },
            onImportArchive = { importPicker.launch() },
            onApiStrategiesClick = onApiStrategiesClick,
            onAddCredentialClick = onAddCredentialClick,
        )

        Spacer(modifier = Modifier.height(16.dp))

        tasks.runningProgress(API_SESSIONS_ARCHIVE_IMPORT_TASK_KEY)?.let {
            ApiReimportProgress(it)
            Spacer(modifier = Modifier.height(8.dp))
        }

        controller.archiveMessage?.let {
            Text(text = it, style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (LocalApiDownloadNotice.current != null) {
            ApiDownloadNoticeBanner()
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (vaultBundle == null) {
            CredentialsLockedBanner(reason = "Show your API credentials")
            Spacer(modifier = Modifier.height(12.dp))
        }

        when {
            isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            snapshot.credentials.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No credentials yet. Click '+ Connect' to add one.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            else -> {
                val filteredCredentials =
                    filterCredentialsByStrategy(
                        credentials = snapshot.credentials,
                        strategyIdByCredential = snapshot.infoByCredential.mapValues { it.value.strategy?.id },
                        selectedStrategyId = selectedStrategyId,
                    )
                val split =
                    splitSessionsByImportState(
                        credentials = filteredCredentials,
                        sessionsByCredential = snapshot.sessionsByCredential,
                        currentStrategyRevisionByCredential = snapshot.infoByCredential.mapValues { it.value.currentRevision },
                        importedSessionRevisions = snapshot.importedSessionRevisions,
                    )

                ApiConnectionsActions(
                    controller = controller,
                    filteredCredentials = filteredCredentials,
                    selectedStrategyId = selectedStrategyId,
                    onStrategySelected = { selectedStrategyId = it },
                    tasks = tasks,
                    isImporting = isImporting,
                )

                Spacer(modifier = Modifier.height(12.dp))

                SecondaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Outstanding (${split.outstandingCount})") },
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Imported (${split.importedCount})") },
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // The Outstanding tab is the working tab: credential cards stay visible even with no
                // outstanding sessions so Download remains reachable. The Imported tab only lists
                // credentials that actually have imported sessions.
                val visibleCredentials =
                    if (selectedTab == 0) {
                        filteredCredentials
                    } else {
                        filteredCredentials.filter { split.importedByCredential[it.id].orEmpty().isNotEmpty() }
                    }

                ApiConnectionsList(
                    controller = controller,
                    visibleCredentials = visibleCredentials,
                    split = split,
                    selectedTab = selectedTab,
                    tasks = tasks,
                    vaultBundle = vaultBundle,
                    dateRangeBySession = dateRangeBySession,
                    isImporting = isImporting,
                    onCopy = { text -> scope.launch { clipboard.setPlainText(text) } },
                    onSessionClick = onSessionClick,
                )
            }
        }
    }

    ApiSessionsDialogs(controller, apiReads, reimports, maintenance, importEngine, onTransactionsImported)
}

@Composable
internal fun StrategyFilterDropdown(
    strategies: List<ApiImportStrategy>,
    selectedStrategyId: ApiImportStrategyId?,
    onStrategySelected: (ApiImportStrategyId?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = strategies.firstOrNull { it.id == selectedStrategyId }?.name ?: ALL_STRATEGIES_LABEL
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("Strategy") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(ALL_STRATEGIES_LABEL) },
                onClick = {
                    onStrategySelected(null)
                    expanded = false
                },
            )
            strategies.forEach { strategy ->
                DropdownMenuItem(
                    text = { Text(strategy.name) },
                    onClick = {
                        onStrategySelected(strategy.id)
                        expanded = false
                    },
                )
            }
        }
    }
}

private const val ALL_STRATEGIES_LABEL = "All strategies"

internal fun List<TaskState>.runningProgress(key: String): Progress? = firstOrNull { it.key == key && it.isRunning }?.progress
