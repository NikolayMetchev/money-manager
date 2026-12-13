package com.moneymanager.ui.screens.apistrategy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.moneymanager.apiimporter.ApiImportReads
import com.moneymanager.apiimporter.ApiSessionImportResult
import com.moneymanager.csvimporter.Reimports
import com.moneymanager.domain.Maintenance
import com.moneymanager.importengineapi.ImportEngine

/** The confirmation and re-import dialogs the controller has waiting. */
@Composable
internal fun ApiSessionsDialogs(
    controller: SessionsController,
    apiReads: ApiImportReads,
    reimports: Reimports,
    maintenance: Maintenance,
    importEngine: ImportEngine,
    onTransactionsImported: () -> Unit,
) {
    controller.pendingImports.firstOrNull()?.let { import ->
        // Keyed, so the next question opens with its own names rather than the last one's edits.
        key(import) {
            CounterpartyConfirmationDialog(
                counterparties = import.counterparties,
                onDismiss = {
                    controller.pendingImports = controller.pendingImports - import
                    import.answer?.complete(null)
                },
                onConfirm = { namesByCounterpartyId ->
                    controller.pendingImports = controller.pendingImports - import
                    val answer = import.answer
                    if (answer != null) {
                        answer.complete(namesByCounterpartyId)
                    } else {
                        controller.startImport(
                            session = import.session,
                            strategy = import.strategy,
                            counterpartyAccountNames = namesByCounterpartyId,
                        )
                    }
                },
            )
        }
    }

    controller.pendingReimport?.let { reimport ->
        ApiReimportDialog(
            session = reimport.session,
            strategy = reimport.strategy,
            apiReads = apiReads,
            reimports = reimports,
            maintenance = maintenance,
            importEngine = importEngine,
            onDismiss = { controller.pendingReimport = null },
            onComplete = { result ->
                controller.pendingReimport = null
                controller.importResultBySession =
                    controller.importResultBySession +
                    (
                        reimport.session.id to
                            ApiSessionImportResult(
                                accountCount = 0,
                                transactionCount = result.rerun.transactionsImported + result.rerun.tradesImported,
                            )
                    )
                controller.refresh()
                onTransactionsImported()
            },
        )
    }

    controller.pendingReimportAll?.let { reimportAll ->
        ApiReimportAllDialog(
            targets = reimportAll.targets,
            apiReads = apiReads,
            reimports = reimports,
            maintenance = maintenance,
            importEngine = importEngine,
            onDismiss = { controller.pendingReimportAll = null },
            onComplete = {
                controller.pendingReimportAll = null
                controller.refresh()
                onTransactionsImported()
            },
        )
    }
}
