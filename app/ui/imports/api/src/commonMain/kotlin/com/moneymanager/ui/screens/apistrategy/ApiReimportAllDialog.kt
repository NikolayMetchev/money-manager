package com.moneymanager.ui.screens.apistrategy

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import com.moneymanager.apiimporter.ApiBulkReimportResult
import com.moneymanager.apiimporter.ApiImportReads
import com.moneymanager.apiimporter.bulkReimportApiSessions
import com.moneymanager.csvimporter.Reimports
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.ApiCredentialId
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.tasks.Progress
import com.moneymanager.ui.components.imports.BulkImportDialogScaffold
import com.moneymanager.ui.components.imports.ImportPlanReport
import com.moneymanager.ui.components.imports.rememberAccountNamer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val logger = Logger.withTag("ApiReimportAllDialog")

/**
 * Re-imports every already-imported session of a credential in one go, oldest first, so a strategy
 * config change applies retroactively across the whole history. Single confirm + aggregated summary —
 * no per-session preview. Mirrors [ApiReimportDialog] by design (see [bulkReimportApiSessions]).
 */
@Composable
fun ApiReimportAllDialog(
    targets: List<ApiReimportTarget>,
    apiReads: ApiImportReads,
    reimports: Reimports,
    maintenance: Maintenance,
    importEngine: ImportEngine,
    onDismiss: () -> Unit,
    onComplete: () -> Unit,
) {
    val importedSessionCount = targets.sumOf { it.importedSessionCount }
    val scope = rememberSchemaAwareCoroutineScope()
    val accountName = rememberAccountNamer(apiReads.accountRepository)
    var isRunning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Progress?>(null) }
    var result by remember { mutableStateOf<ApiBulkReimportResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BulkImportDialogScaffold(
        pendingTitle = "Re-import all sessions",
        completeTitle = "Re-import complete",
        result = result,
        isRunning = isRunning,
        confirmLabel = "Re-import $importedSessionCount session${if (importedSessionCount == 1) "" else "s"}",
        confirmEnabled = true,
        onRun = {
            isRunning = true
            errorMessage = null
            scope.launch {
                try {
                    result =
                        reimports.exclusively {
                            var total = ApiBulkReimportResult(sessionsReimported = 0)
                            targets.forEach { target ->
                                val done =
                                    bulkReimportApiSessions(
                                        credentialId = target.credentialId,
                                        strategy = target.strategy,
                                        apiReads = apiReads,
                                        reads = reimports.reads,
                                        maintenance = maintenance,
                                        importEngine = importEngine,
                                        onProgress = { progress = it },
                                    )
                                total =
                                    ApiBulkReimportResult(
                                        sessionsReimported = total.sessionsReimported + done.sessionsReimported,
                                        failures = total.failures + done.failures,
                                        plan = total.plan + done.plan,
                                    )
                            }
                            total
                        }
                } catch (expected: CancellationException) {
                    throw expected
                } catch (expected: Exception) {
                    logger.e(expected) { "Bulk re-import failed: ${expected.message}" }
                    errorMessage = "Re-import failed: ${expected.message}"
                } finally {
                    isRunning = false
                    progress = null
                }
            }
        },
        onDismiss = onDismiss,
        onComplete = onComplete,
        report = { finished ->
            Text(
                text = "Re-imported ${finished.sessionsReimported} session(s) under ${targets.map {
                    it.strategy.name
                }.distinct().joinToString { "\"$it\"" }}.",
                style = MaterialTheme.typography.bodyMedium,
            )
            ImportPlanReport(finished.plan, accountName)
            if (finished.failures.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text =
                        "${finished.failures.size} session(s) failed. Their data may be partially " +
                            "changed — re-run once the cause is fixed:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                finished.failures.forEach { failure ->
                    Text(
                        text = "Session #${failure.sessionId.id}: ${failure.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
    ) {
        Text(
            text =
                "Applies the current strategy configuration to all $importedSessionCount " +
                    "already-imported session${if (importedSessionCount == 1) "" else "s"} retroactively, " +
                    "oldest first.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (isRunning) {
            Spacer(modifier = Modifier.height(12.dp))
            ApiReimportProgress(progress ?: Progress("Starting re-import"))
        }
        errorMessage?.let {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}
