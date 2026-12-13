package com.moneymanager.ui.screens.apistrategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.apiimport.API_DOWNLOAD_ALL_TASK_KEY
import com.moneymanager.apiimport.API_IMPORT_ALL_TASK_KEY
import com.moneymanager.apiimport.ApiSessionsSplit
import com.moneymanager.apiimport.apiDownloadTaskKey
import com.moneymanager.apiimport.apiImportTaskKey
import com.moneymanager.apiimport.sessionsToImportInBulk
import com.moneymanager.apiimporter.ApiSessionsArchive
import com.moneymanager.compose.scrollbar.VerticalScrollbarForLazyList
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialBundle
import com.moneymanager.domain.model.ApiCredential
import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.ApiSession
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.timeline.ImportFileDateRange
import com.moneymanager.domain.repository.ApiImportStrategyReadRepository
import com.moneymanager.domain.repository.ApiSessionReadRepository
import com.moneymanager.tasks.TaskState
import com.moneymanager.tasks.isRunning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The screen's title and the actions on the whole list of sessions. */
@Composable
internal fun ApiSessionsHeader(
    controller: SessionsController,
    apiSessionRepository: ApiSessionReadRepository,
    apiImportStrategyRepository: ApiImportStrategyReadRepository,
    scope: CoroutineScope,
    archiveImportRunning: Boolean,
    onExportArchive: (String) -> Unit,
    onImportArchive: () -> Unit,
    onApiStrategiesClick: () -> Unit,
    onAddCredentialClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = "API Sessions", style = MaterialTheme.typography.headlineMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = {
                // Built at click time: a snapshot taken when the session list changed would miss the
                // requests a download records after its session appears.
                scope.launch {
                    runCatchingCancellable { ApiSessionsArchive.export(apiSessionRepository, apiImportStrategyRepository) }
                        .onSuccess { onExportArchive(it) }
                        .onFailure { controller.archiveMessage = "Failed to export API sessions: ${it.message}" }
                }
            }) { Text("Export") }
            TextButton(
                onClick = { onImportArchive() },
                enabled = !archiveImportRunning,
            ) { Text("Import") }
            TextButton(onClick = onApiStrategiesClick) { Text("Strategies") }
            TextButton(onClick = onAddCredentialClick) { Text("+ Connect") }
        }
    }
}

/** The strategy filter and the buttons that act on every connection it leaves. */
@Composable
internal fun ApiConnectionsActions(
    controller: SessionsController,
    filteredCredentials: List<ApiCredential>,
    selectedStrategyId: ApiImportStrategyId?,
    onStrategySelected: (ApiImportStrategyId?) -> Unit,
    tasks: List<TaskState>,
    isImporting: (ApiSessionId) -> Boolean,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StrategyFilterDropdown(
            strategies = controller.snapshot.strategies,
            selectedStrategyId = selectedStrategyId,
            onStrategySelected = onStrategySelected,
            modifier = Modifier.weight(1f),
        )
        // Both follow the strategy filter, so they can refresh just one provider's sessions.
        Button(
            onClick = { controller.downloadAll(filteredCredentials) },
            enabled = !tasks.isRunning(API_DOWNLOAD_ALL_TASK_KEY),
        ) {
            Text("Download all (${filteredCredentials.size})")
        }
        // What "Import all" would import: sessions never imported. One imported under an older
        // strategy revision is left for its card's re-import.
        val importableCount =
            sessionsToImportInBulk(
                sessions = filteredCredentials.flatMap { controller.snapshot.sessionsByCredential[it.id].orEmpty() },
                credentialIds = filteredCredentials.filter { it.strategyId != null }.map { it.id }.toSet(),
                everImportedSessionIds = controller.snapshot.everImportedSessionIds,
            ).size
        Button(
            onClick = { controller.importAll(filteredCredentials) },
            enabled = importableCount > 0 && !tasks.isRunning(API_IMPORT_ALL_TASK_KEY),
        ) {
            Text("Import all ($importableCount)")
        }
        // Every imported session of the filtered connections, as each card's own "Re-import all" does for one.
        val reimportableByCredential =
            filteredCredentials
                .filter { it.strategyId != null }
                .associateWith { credential ->
                    controller.snapshot.sessionsByCredential[credential.id].orEmpty().count {
                        it.id in controller.snapshot.everImportedSessionIds
                    }
                }.filterValues { it > 0 }
        val reimportableCount = reimportableByCredential.values.sum()
        Button(
            onClick = { controller.requestReimportAll(reimportableByCredential) },
            enabled =
                reimportableCount > 0 &&
                    !tasks.isRunning(API_IMPORT_ALL_TASK_KEY) &&
                    filteredCredentials.none { credential ->
                        controller.snapshot.sessionsByCredential[credential.id]
                            .orEmpty()
                            .any { isImporting(it.id) }
                    },
        ) {
            Text("Re-import all ($reimportableCount)")
        }
    }
}

/** A card per connection, with the sessions of the tab shown. */
@Composable
internal fun ApiConnectionsList(
    controller: SessionsController,
    visibleCredentials: List<ApiCredential>,
    split: ApiSessionsSplit,
    selectedTab: Int,
    tasks: List<TaskState>,
    vaultBundle: CredentialBundle?,
    dateRangeBySession: Map<String, ImportFileDateRange>,
    isImporting: (ApiSessionId) -> Boolean,
    onCopy: (String) -> Unit,
    onSessionClick: (ApiSession) -> Unit,
) {
    val lazyListState = rememberLazyListState()
    Box(modifier = Modifier.fillMaxSize()) {
        if (visibleCredentials.isEmpty()) {
            Text(
                text =
                    if (selectedTab == 0) {
                        "No credentials for this strategy. Click '+ Connect' to add one."
                    } else {
                        "No imported sessions yet."
                    },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        LazyColumn(state = lazyListState, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(visibleCredentials.size) { index ->
                val credential = visibleCredentials[index]
                val credentialSessions =
                    if (selectedTab == 0) {
                        split.outstandingByCredential[credential.id].orEmpty()
                    } else {
                        split.importedByCredential[credential.id].orEmpty()
                    }
                val info = controller.snapshot.infoByCredential[credential.id]
                val isDownloading = tasks.isRunning(apiDownloadTaskKey(credential.id))
                CredentialCard(
                    credential = credential,
                    dateRangeBySession = dateRangeBySession,
                    providerLabel = info?.strategyName,
                    requiresSigning = info?.requiresSigning == true,
                    transactionsBlockReason = info?.transactionsBlockReason,
                    secrets = info?.strategyName?.let { vaultBundle?.apiCredential(it) },
                    signingKeyError = controller.signingKeyErrorByCredential[credential.id],
                    onGenerateSigningKey = { controller.generateSigningKey(credential, info?.strategyName) },
                    onCopyText = onCopy,
                    sessions = credentialSessions,
                    isDownloading = isDownloading,
                    downloadResult = controller.downloadResultByCredential[credential.id],
                    authFailure = controller.authFailureByCredential[credential.id],
                    strategy = info?.strategy,
                    otherTokens =
                        vaultBundle
                            ?.apiCredentials
                            .orEmpty()
                            .filter {
                                it.strategyName != info?.strategyName
                            }.map { it.token }
                            .toSet(),
                    onTokenSaved = { controller.startDownload(credential, false) },
                    downloadProgress = tasks.runningProgress(apiDownloadTaskKey(credential.id)),
                    importResultBySession = controller.importResultBySession,
                    importErrorBySession = controller.importErrorBySession,
                    // A running import reports through its task; before that, the discovery scan
                    // reports here.
                    importProgressBySession =
                        controller.importProgressBySession +
                            credentialSessions.mapNotNull { session ->
                                tasks.runningProgress(apiImportTaskKey(session.id))?.let { session.id to it }
                            },
                    importedSessionRevisions = controller.snapshot.importedSessionRevisions,
                    selectedStrategyRevision = info?.currentRevision,
                    isImportingSession = isImporting,
                    hasEverBeenImported = { sessionId -> sessionId in controller.snapshot.everImportedSessionIds },
                    importedSessionCount =
                        controller.snapshot.sessionsByCredential[credential.id].orEmpty().count {
                            it.id in controller.snapshot.everImportedSessionIds
                        },
                    isAnySessionImporting =
                        controller.snapshot.sessionsByCredential[credential.id]
                            .orEmpty()
                            .any { isImporting(it.id) },
                    forceFullDownload = credential.id in controller.forceFullDownloadByCredential,
                    onForceFullDownloadChange = { checked ->
                        controller.forceFullDownloadByCredential =
                            if (checked) {
                                controller.forceFullDownloadByCredential + credential.id
                            } else {
                                controller.forceFullDownloadByCredential - credential.id
                            }
                    },
                    onDownload = {
                        val forceFull = credential.id in controller.forceFullDownloadByCredential
                        controller.forceFullDownloadByCredential = controller.forceFullDownloadByCredential - credential.id
                        controller.startDownload(credential, forceFull)
                    },
                    onImport = { session -> controller.importSession(credential, session) },
                    onReimport = { session -> controller.requestReimport(credential, session) },
                    onReimportAll = { importedCount -> controller.requestReimportAll(credential, importedCount) },
                    onSessionClick = onSessionClick,
                    onCopyError = onCopy,
                )
            }
        }
        VerticalScrollbarForLazyList(
            lazyListState = lazyListState,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        )
    }
}
