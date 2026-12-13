package com.moneymanager.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.moneymanager.ui.screens.transactions.TradeEntryDialog
import com.moneymanager.ui.screens.transactions.TransactionEditDialog

/** The dialogs opened from the app's chrome rather than from one screen. */
@Composable
internal fun AppDialogs(
    host: AppHost,
    viewState: AppViewState,
    editingLocked: Boolean,
) {
    if (viewState.showTransactionDialog && !editingLocked) {
        TransactionEditDialog(
            accountRepository = host.services.accounts.accountRepository,
            categoryRepository = host.services.accounts.categoryRepository,
            currencyRepository = host.services.accounts.currencyRepository,
            attributeTypeRepository = host.services.transactions.attributeTypeRepository,
            personRepository = host.services.people.personRepository,
            maintenance = host.services.imports.maintenance,
            preSelectedSourceAccountId = viewState.preSelectedAccountId,
            preSelectedAssetId = viewState.preSelectedAssetId,
            onDismiss = {
                viewState.showTransactionDialog = false
                viewState.preSelectedAccountId = null
                viewState.preSelectedAssetId = null
            },
            onSaved = {
                viewState.transactionRefreshTrigger++
            },
        )
    }

    if (viewState.showTradeDialog && !editingLocked) {
        TradeEntryDialog(
            accountRepository = host.services.accounts.accountRepository,
            categoryRepository = host.services.accounts.categoryRepository,
            personRepository = host.services.people.personRepository,
            currencyRepository = host.services.accounts.currencyRepository,
            cryptoRepository = host.services.accounts.cryptoRepository,
            maintenance = host.services.imports.maintenance,
            onDismiss = { viewState.showTradeDialog = false },
            onSaved = { viewState.transactionRefreshTrigger++ },
        )
    }

    if (viewState.showConflictDownloadConfirm) {
        AlertDialog(
            onDismissRequest = { viewState.showConflictDownloadConfirm = false },
            title = { Text("Discard local changes?") },
            text = {
                Text(
                    "Another device changed this database since your last sync. Downloading now will " +
                        "discard your local unsynced changes. This can't be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewState.showConflictDownloadConfirm = false
                    host.remoteController?.let { controller -> host.onReplaceDatabase { controller.download(it) } }
                }) { Text("Discard local") }
            },
            dismissButton = {
                TextButton(onClick = { viewState.showConflictDownloadConfirm = false }) { Text("Cancel") }
            },
        )
    }
}
