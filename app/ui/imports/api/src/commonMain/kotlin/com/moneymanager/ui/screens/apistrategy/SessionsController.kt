package com.moneymanager.ui.screens.apistrategy

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.apiimport.API_DOWNLOAD_ALL_TASK_KEY
import com.moneymanager.apiimport.API_IMPORT_ALL_TASK_KEY
import com.moneymanager.apiimport.ApiConnectionsSnapshot
import com.moneymanager.apiimport.ApiDownloadOutcome
import com.moneymanager.apiimport.ApiImportListener
import com.moneymanager.apiimport.ApiImportService
import com.moneymanager.apiimport.apiDownloadTaskKey
import com.moneymanager.apiimport.apiImportTaskKey
import com.moneymanager.apiimport.displaySummary
import com.moneymanager.apiimport.loadApiConnectionsSnapshot
import com.moneymanager.apiimport.storeNewSigningKey
import com.moneymanager.apiimporter.ApiSessionDownloadResult
import com.moneymanager.apiimporter.ApiSessionImportResult
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.domain.model.ApiCredential
import com.moneymanager.domain.model.ApiCredentialId
import com.moneymanager.domain.model.ApiSession
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.repository.ApiImportStrategyReadRepository
import com.moneymanager.domain.repository.ApiSessionReadRepository
import com.moneymanager.tasks.Progress
import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The downloads and imports the API Sessions screen starts, and what each has said so far. Results stay here, per session
 * or per connection, while the tasks themselves run in the [TaskManager].
 */
@Stable
internal class SessionsController(
    private val apiImportService: ApiImportService,
    private val apiSessionRepository: ApiSessionReadRepository,
    private val apiImportStrategyRepository: ApiImportStrategyReadRepository,
    private val deviceId: DeviceId,
    private val taskManager: TaskManager,
    private val vault: CredentialVault,
    private val scope: CoroutineScope,
    onTransactionsImported: () -> Unit,
) {
    var snapshot by mutableStateOf(ApiConnectionsSnapshot())
    var isLoading by mutableStateOf(true)

    var importResultBySession by mutableStateOf<Map<ApiSessionId, ApiSessionImportResult>>(emptyMap())
    var importErrorBySession by mutableStateOf<Map<ApiSessionId, String>>(emptyMap())
    var importProgressBySession by mutableStateOf<Map<ApiSessionId, Progress>>(emptyMap())

    // Sessions whose import was clicked but whose background task has not yet registered — the gap covers
    // the counterparty-discovery scan and the engine's initial index build, both of which can run for
    // seconds on a large database with no progress callback. Tracking it here lets the button grey out and
    // a progress indicator appear the instant Import is pressed, rather than only once real progress arrives.
    var preparingImportSessions by mutableStateOf<Set<ApiSessionId>>(emptySet())

    // Per-credential download result state (cleared when a new download starts)
    var downloadResultByCredential by mutableStateOf<Map<ApiCredentialId, ApiSessionDownloadResult>>(emptyMap())

    // Credentials whose last download was rejected as unauthorised: the card asks for a new token.
    var authFailureByCredential by mutableStateOf<Map<ApiCredentialId, ApiDownloadOutcome.AuthFailed>>(emptyMap())

    // Credentials whose next download should ignore what earlier sessions already covered. Consumed by
    // that download, so the box visibly unticks rather than silently leaving every later download a
    // full re-sweep.
    var forceFullDownloadByCredential by mutableStateOf<Set<ApiCredentialId>>(emptySet())
    var signingKeyErrorByCredential by mutableStateOf<Map<ApiCredentialId, String>>(emptyMap())

    // Confirmations waiting for a person, shown one at a time: a card's import, or a bulk run waiting on [answer].
    var pendingImports by mutableStateOf<List<PendingApiImport>>(emptyList())
    var pendingReimport by mutableStateOf<PendingApiReimport?>(null)
    var pendingReimportAll by mutableStateOf<PendingApiReimportAll?>(null)

    /** The counts of the last archive import or export, or why it failed. */
    var archiveMessage by mutableStateOf<String?>(null)

    fun refresh() {
        scope.launch {
            try {
                snapshot =
                    loadApiConnectionsSnapshot(
                        apiSessionRepository,
                        apiImportStrategyRepository,
                        deviceId,
                        apiImportService::transactionsBlockReason,
                    )
            } finally {
                isLoading = false
            }
        }
    }

    // Keeps the cards current while a download or import runs, whichever button started it.
    val importListener =
        ApiImportListener(
            onSessionCreated = { _, _ -> refresh() },
            onDownloaded = { credentialId, result ->
                downloadResultByCredential = downloadResultByCredential + (credentialId to result)
                refresh()
            },
            onImported = { sessionId, result ->
                importResultBySession = importResultBySession + (sessionId to result)
                refresh()
                onTransactionsImported()
            },
            confirmCounterparties = { attention ->
                val answer = CompletableDeferred<Map<String, String>?>()
                val pending = PendingApiImport(attention.session, attention.strategy, attention.counterparties, answer)
                pendingImports = pendingImports + pending
                try {
                    answer.await()
                } finally {
                    // A cancelled run takes its question with it.
                    pendingImports = pendingImports - pending
                }
            },
        )

    fun startImport(
        session: ApiSession,
        strategy: ApiImportStrategy,
        counterpartyAccountNames: Map<String, String>,
    ) {
        taskManager.start(
            key = apiImportTaskKey(session.id),
            title = "Import",
            initialDetail = "Starting import for session #${session.id}.",
        ) {
            val result = apiImportService.import(this, session.id, strategy, counterpartyAccountNames)
            importListener.onImported(session.id, result)
            result.displaySummary()
        }
    }

    fun startDownload(
        credential: ApiCredential,
        forceFull: Boolean,
    ) {
        if (taskManager.isRunning(apiDownloadTaskKey(credential.id))) return
        downloadResultByCredential = downloadResultByCredential - credential.id
        authFailureByCredential = authFailureByCredential - credential.id
        taskManager.start(
            key = apiDownloadTaskKey(credential.id),
            title = "Download",
            initialDetail = "Fetching credentials.",
        ) {
            val outcome = apiImportService.download(this, credential, forceFull, importListener)
            if (outcome is ApiDownloadOutcome.AuthFailed) authFailureByCredential = authFailureByCredential + (credential.id to outcome)
            outcome.message
        }
    }

    fun downloadAll(targets: List<ApiCredential>) {
        val forceFullIds = forceFullDownloadByCredential.intersect(targets.map { it.id }.toSet())
        forceFullDownloadByCredential = forceFullDownloadByCredential - forceFullIds
        scope.launch {
            // Unlock before starting the task, so declining the prompt doesn't leave a failed task behind.
            try {
                vault.requireUnlocked("Download all APIs")
            } catch (_: CredentialVaultLockedException) {
                return@launch
            }
            taskManager.start(
                key = API_DOWNLOAD_ALL_TASK_KEY,
                title = "Download all",
                initialDetail = "Downloading ${targets.size} API connection(s).",
            ) {
                apiImportService
                    .downloadAndImportAll(this, targets, forceFullIds, importListener, importSessions = false)
                    .summary()
            }
        }
    }

    fun importAll(targets: List<ApiCredential>) {
        taskManager.start(
            key = API_IMPORT_ALL_TASK_KEY,
            title = "Import all",
            initialDetail = "Importing the sessions of ${targets.size} API connection(s).",
        ) {
            apiImportService
                .downloadAndImportAll(this, targets, listener = importListener, downloadSessions = false)
                .summary()
        }
    }

    /** Asks what to call the session's counterparties where the strategy wants that confirmed, else imports it. */
    fun importSession(
        credential: ApiCredential,
        session: ApiSession,
    ) {
        importResultBySession = importResultBySession - session.id
        importErrorBySession = importErrorBySession - session.id
        // Mark it importing synchronously so the button greys and a progress
        // indicator appears immediately, before the discovery scan below runs.
        preparingImportSessions = preparingImportSessions + session.id
        scope.launch {
            try {
                val strategy =
                    apiImportService.resolveStrategy(credential) ?: run {
                        importErrorBySession =
                            importErrorBySession + (session.id to "No import strategy configured")
                        return@launch
                    }
                // Safe for all providers: returns empty when the strategy has no
                // counterparty field, skipping the confirmation dialog. Its
                // sub-step progress surfaces on the same bar as the import phases.
                val suggestions =
                    apiImportService.counterpartiesToConfirm(
                        sessionId = session.id,
                        strategy = strategy,
                        onProgress = { progress ->
                            importProgressBySession = importProgressBySession + (session.id to progress)
                        },
                    )
                if (suggestions.isEmpty()) {
                    // startImport registers the task synchronously, so
                    // isImportingSession and its progress carry across the handoff.
                    startImport(session, strategy, emptyMap())
                } else {
                    pendingImports = pendingImports +
                        PendingApiImport(
                            session = session,
                            strategy = strategy,
                            counterparties = suggestions,
                        )
                }
            } finally {
                preparingImportSessions = preparingImportSessions - session.id
                importProgressBySession = importProgressBySession - session.id
            }
        }
    }

    fun requestReimport(
        credential: ApiCredential,
        session: ApiSession,
    ) {
        scope.launch {
            val strategy =
                apiImportService.resolveStrategy(credential) ?: run {
                    importErrorBySession =
                        importErrorBySession + (session.id to "No import strategy configured")
                    return@launch
                }
            pendingReimport = PendingApiReimport(session = session, strategy = strategy)
        }
    }

    fun requestReimportAll(
        credential: ApiCredential,
        importedCount: Int,
    ) {
        scope.launch {
            val strategy = apiImportService.resolveStrategy(credential) ?: return@launch
            pendingReimportAll =
                PendingApiReimportAll(
                    listOf(ApiReimportTarget(credential.id, strategy, importedCount)),
                )
        }
    }

    fun requestReimportAll(reimportableByCredential: Map<ApiCredential, Int>) {
        scope.launch {
            val targets =
                reimportableByCredential.mapNotNull { [credential, count] ->
                    apiImportService.resolveStrategy(credential)?.let {
                        ApiReimportTarget(credential.id, it, count)
                    }
                }
            if (targets.isNotEmpty()) pendingReimportAll = PendingApiReimportAll(targets)
        }
    }

    fun generateSigningKey(
        credential: ApiCredential,
        strategyName: String?,
    ) {
        signingKeyErrorByCredential = signingKeyErrorByCredential - credential.id
        scope.launch {
            val name = strategyName ?: return@launch
            val error = vault.storeNewSigningKey(name)
            if (error == null) {
                refresh()
            } else {
                signingKeyErrorByCredential = signingKeyErrorByCredential + (credential.id to error)
            }
        }
    }
}
