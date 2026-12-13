@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.AttributeType
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.components.LoadingTextButton
import com.moneymanager.ui.components.transactions.EditableAttribute
import com.moneymanager.ui.components.transactions.EditableAttributesSection
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.util.onEnterKeyDown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun TransactionEditDialog(
    transaction: Transfer? = null,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    currencyRepository: CurrencyReadRepository,
    attributeTypeRepository: AttributeTypeReadRepository,
    personRepository: PersonReadRepository,
    cryptoRepository: CryptoReadRepository? = null,
    maintenance: Maintenance,
    preSelectedSourceAccountId: AccountId? = null,
    preSelectedAssetId: AssetId? = null,
    // Both needed for the reversal section (edit mode only); without them it's left out.
    transactionRepository: TransactionReadRepository? = null,
    relationshipRepository: RelationshipReadRepository? = null,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
) {
    val isEditMode = transaction != null
    val form = remember { TransactionFormState(transaction, preSelectedSourceAccountId, preSelectedAssetId) }

    val scope = rememberSchemaAwareCoroutineScope()
    val importEngine = LocalImportEngine.current

    // Attribute state - in edit mode, initialize from transaction's embedded attributes
    // (already loaded by TransactionsScreen via getTransactionById which calls loadAttributesForTransfer)
    var existingAttributeTypes by remember { mutableStateOf<List<AttributeType>>(emptyList()) }

    // Load existing attribute types for autocomplete
    LaunchedEffect(Unit) {
        attributeTypeRepository.getAll().collect { types ->
            existingAttributeTypes = types
        }
    }

    // Focus the first field on open so Enter has a focused field to route through (the key-event handler
    // only fires while a field inside the dialog is focused).
    LaunchedEffect(Unit) { val _ = runCatching { form.sourceFocusRequester.requestFocus() } }

    val submit: () -> Unit = submit@{
        // An edit that changes nothing is ignored, as the disabled Save button is.
        if (form.isSaving || !form.validate() || !form.hasChanges) return@submit
        form.isSaving = true
        form.errorMessage = null
        scope.launch {
            try {
                saveTransaction(form, importEngine, currencyRepository)
                maintenance.refreshMaterializedViews()

                onSaved()
                onDismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                logger.e(expected) {
                    "Failed to ${if (isEditMode) "update" else "create"} transaction: ${expected.message}"
                }
                form.errorMessage =
                    "Failed to ${if (isEditMode) "update" else "create"} transaction: ${expected.message}"
                form.isSaving = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!form.isSaving) onDismiss() },
        title = { Text(if (isEditMode) "Edit Transaction" else "Create New Transaction") },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp)
                        .onEnterKeyDown(submit),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TransactionFields(
                    form = form,
                    accountRepository = accountRepository,
                    categoryRepository = categoryRepository,
                    personRepository = personRepository,
                    currencyRepository = currencyRepository,
                    cryptoRepository = cryptoRepository,
                    submit = submit,
                )

                EditableAttributesSection(
                    editableAttributes = form.editableAttributes,
                    existingAttributeTypes = existingAttributeTypes,
                    isSaving = form.isSaving,
                    onAttributesChange = { form.editableAttributes = it },
                    onAddAttribute = {
                        form.editableAttributes = form.editableAttributes + (form.nextTempId to EditableAttribute("", "", it))
                        form.nextTempId--
                    },
                )

                if (transaction != null && transactionRepository != null && relationshipRepository != null) {
                    ReversalLinkSection(
                        transfer = transaction,
                        transactionRepository = transactionRepository,
                        relationshipRepository = relationshipRepository,
                        accountRepository = accountRepository,
                        maintenance = maintenance,
                        enabled = !form.isSaving,
                        onChanged = {
                            onSaved()
                            onDismiss()
                        },
                    )
                }

                form.errorMessage?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            LoadingTextButton(
                onClick = submit,
                enabled = !form.isSaving && form.hasChanges,
                loading = form.isSaving,
                label = if (isEditMode) "Update" else "Create",
            )
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !form.isSaving,
            ) {
                Text("Cancel")
            }
        },
    )
}
