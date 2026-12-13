package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Trade
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importengineapi.deleteTransaction
import com.moneymanager.importengineapi.setBreakdown
import com.moneymanager.ui.components.DestructiveConfirmDialog
import com.moneymanager.ui.foundation.LocalImportEngine
import kotlinx.coroutines.flow.first

@Composable
internal fun TradeEditDialogHost(
    state: TransactionsDialogState,
    transactionRepository: TransactionReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    currencyRepository: CurrencyReadRepository,
    cryptoRepository: CryptoReadRepository?,
    tradeRepository: TradeReadRepository?,
    relationshipRepository: RelationshipReadRepository?,
    maintenance: Maintenance,
) {
    var tradeToEdit by remember { mutableStateOf<Trade?>(null) }
    var tradeFees by remember { mutableStateOf<List<Transfer>>(emptyList()) }

    LaunchedEffect(state.tradeIdToEdit, tradeRepository, relationshipRepository) {
        val id = state.tradeIdToEdit
        if (id == null || tradeRepository == null) {
            tradeToEdit = null
            tradeFees = emptyList()
        } else {
            tradeToEdit = tradeRepository.getTradeById(id).first()
            val feeIds =
                relationshipRepository
                    ?.getByTransaction(id)
                    ?.first()
                    .orEmpty()
                    .filter { it.relationshipType.id.id == WellKnownIds.FEE_RELATIONSHIP_TYPE_ID }
                    .flatMap { it.othersThan(id) }
                    .filterIsInstance<TransferId>()
            tradeFees = feeIds.mapNotNull { transactionRepository.getTransactionById(it.id).first() }
        }
    }

    val editedTradeId = state.tradeIdToEdit
    if (editedTradeId != null && tradeRepository != null && cryptoRepository != null) {
        tradeToEdit?.let { trade ->
            TradeEntryDialog(
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
                currencyRepository = currencyRepository,
                cryptoRepository = cryptoRepository,
                maintenance = maintenance,
                trade = trade,
                feeTransfers = tradeFees,
                onDismiss = { state.tradeIdToEdit = null },
                onSaved = { state.refreshTrigger++ },
            )
        }
    }
}

@Composable
internal fun BreakdownDialogHost(
    state: TransactionsDialogState,
    transactionRepository: TransactionReadRepository,
    relationshipRepository: RelationshipReadRepository?,
    transferSourceRepository: TransferSourceReadRepository?,
    maintenance: Maintenance,
) {
    var breakdownEdit by remember { mutableStateOf<BreakdownEdit?>(null) }
    val importEngine = LocalImportEngine.current
    LaunchedEffect(state.breakdownWholeId) {
        val whole = state.breakdownWholeId
        breakdownEdit =
            if (whole != null && relationshipRepository != null && transferSourceRepository != null) {
                loadBreakdownEdit(relationshipRepository, transactionRepository, transferSourceRepository, whole)
            } else {
                null
            }
    }
    breakdownEdit?.let { edit ->
        if (edit.imported) {
            AlertDialog(
                onDismissRequest = { state.breakdownWholeId = null },
                title = { Text("Imported breakdown") },
                text = { Text("This breakdown came with an import. Change it at its source and re-import.") },
                confirmButton = { TextButton(onClick = { state.breakdownWholeId = null }) { Text("OK") } },
            )
        } else {
            BreakdownDialog(
                whole = edit.whole,
                existing = edit.items,
                onDismiss = { state.breakdownWholeId = null },
                onSave = { items ->
                    try {
                        importEngine.setBreakdown(edit.whole, items, replacing = edit.items.map { it.id })
                    } catch (expected: Exception) {
                        if (expected is kotlinx.coroutines.CancellationException) throw expected
                        // A failed write may have left some of it in place, so a retry must replace what is there now.
                        if (relationshipRepository != null && transferSourceRepository != null) {
                            breakdownEdit =
                                loadBreakdownEdit(relationshipRepository, transactionRepository, transferSourceRepository, edit.whole.id)
                        }
                        throw expected
                    }
                    // Committed: a failed refresh only leaves the list stale, and must not offer a retry that books it again.
                    try {
                        maintenance.refreshMaterializedViews()
                    } catch (expected: Exception) {
                        if (expected is kotlinx.coroutines.CancellationException) throw expected
                        logger.w(expected) { "Refreshing the views after a breakdown failed" }
                    }
                    state.refreshTrigger++
                    state.breakdownWholeId = null
                },
            )
        }
    }
}

@Composable
internal fun DeleteRowDialogHost(
    state: TransactionsDialogState,
    maintenance: Maintenance,
) {
    val importEngine = LocalImportEngine.current
    state.rowToDelete?.let { row ->
        val kindLabel = row.kind.displayLabel().lowercase()
        DestructiveConfirmDialog(
            title = "Delete Transaction",
            targetName = row.description.ifBlank { "this $kindLabel" },
            consequence = "This $kindLabel is removed from every account it touches. Linked fees and relationships go with it.",
            failureMessage = "Failed to delete transaction",
            onConfirm = {
                importEngine.deleteTransaction(row.transactionId)
                maintenance.refreshMaterializedViews()
                state.refreshTrigger++
                state.rowToDelete = null
            },
            onDismiss = { state.rowToDelete = null },
        )
    }
}

@Composable
internal fun TransactionEditDialogHost(
    state: TransactionsDialogState,
    transactionRepository: TransactionReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    currencyRepository: CurrencyReadRepository,
    cryptoRepository: CryptoReadRepository?,
    attributeTypeRepository: AttributeTypeReadRepository,
    personRepository: PersonReadRepository,
    relationshipRepository: RelationshipReadRepository?,
    maintenance: Maintenance,
) {
    var transactionToEdit by remember { mutableStateOf<Transfer?>(null) }

    // Only the id is kept: the transfer itself is fetched from the repository.
    LaunchedEffect(state.transactionIdToEdit) {
        val id = state.transactionIdToEdit
        transactionToEdit =
            if (id != null) {
                transactionRepository.getTransactionById(id.id).first()
            } else {
                null
            }
    }

    transactionToEdit?.let { transfer ->
        TransactionEditDialog(
            transaction = transfer,
            accountRepository = accountRepository,
            categoryRepository = categoryRepository,
            currencyRepository = currencyRepository,
            cryptoRepository = cryptoRepository,
            attributeTypeRepository = attributeTypeRepository,
            personRepository = personRepository,
            maintenance = maintenance,
            transactionRepository = transactionRepository,
            relationshipRepository = relationshipRepository,
            onDismiss = { state.transactionIdToEdit = null },
            onSaved = { state.refreshTrigger++ },
        )
    }
}
