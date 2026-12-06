package com.moneymanager.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import co.touchlab.kermit.Logger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonAttributeReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.ImportAccountIntent
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportOwnershipIntent
import com.moneymanager.importengineapi.LocalAccountKey
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.util.onEnterKeyDown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.time.Clock

private val logger = Logger.withTag("CreateAccountDialog")

/**
 * A dialog for creating a new account with optional category and owner selection.
 * Supports inline category and person creation via nested dialogs.
 */
@Composable
fun CreateAccountDialog(
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    personAttributeRepository: PersonAttributeReadRepository? = null,
    attributeTypeRepository: AttributeTypeReadRepository? = null,
    onDismiss: () -> Unit,
    onAccountCreated: ((AccountId) -> Unit)? = null,
    initialName: String = "",
    // Account names are globally unique (account.name UNIQUE). Passing the current names lets the dialog
    // reject a clash before submitting instead of surfacing a raw constraint-violation message; callers
    // that don't have the list handy still fail safely via the submit-time catch below.
    existingNames: Set<String> = emptySet(),
) {
    val accountState = rememberAccountDialogState(initialName = initialName, initialCategoryId = -1L)
    var selectedOwnerIds by remember { mutableStateOf(emptySet<Long>()) }

    val categories by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        categoryRepository.getAllCategories()
    }
    val people by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        personRepository.getAllPeople()
    }
    val scope = rememberSchemaAwareCoroutineScope()
    val importEngine = LocalImportEngine.current

    val nameFocusRequester = remember { FocusRequester() }

    // Focus the name field on open so the user can type immediately and Enter has a focused field to
    // route through (the key-event handler only fires while a field inside the dialog is focused).
    LaunchedEffect(Unit) { val _ = runCatching { nameFocusRequester.requestFocus() } }

    val submit: () -> Unit = submit@{
        if (accountState.isSaving) return@submit
        if (accountState.name.isBlank()) {
            accountState.errorMessage = "Account name is required"
            accountState.nameError = true
            nameFocusRequester.requestFocus()
        } else if (existingNames.contains(accountState.name.trim())) {
            accountState.errorMessage = "An account named \"${accountState.name.trim()}\" already exists"
            accountState.nameError = true
            nameFocusRequester.requestFocus()
        } else {
            accountState.isSaving = true
            accountState.errorMessage = null
            scope.launch {
                try {
                    val now = Clock.System.now()
                    val key = LocalAccountKey("new-account")
                    val result =
                        importEngine.import(
                            ImportBatch.manualEdits(
                                accounts =
                                    listOf(
                                        ImportAccountIntent(
                                            key = key,
                                            source = Source.Manual,
                                            name = accountState.name.trim(),
                                            openingDate = now,
                                            categoryId = accountState.selectedCategoryId,
                                        ),
                                    ),
                                ownerships =
                                    selectedOwnerIds.map { personId ->
                                        ImportOwnershipIntent(
                                            source = Source.Manual,
                                            existingPersonId = PersonId(personId),
                                            account = AccountRef.Local(key),
                                        )
                                    },
                            ),
                        )
                    onAccountCreated?.invoke(result.createdAccountIds.getValue(key))
                    onDismiss()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (expected: Exception) {
                    logger.e(expected) { "Failed to create account: ${expected.message}" }
                    accountState.errorMessage =
                        if (expected.message.isAccountNameUniqueViolation()) {
                            "An account named \"${accountState.name.trim()}\" already exists"
                        } else {
                            "Failed to create account: ${expected.message}"
                        }
                    accountState.isSaving = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!accountState.isSaving) onDismiss() },
        title = { Text("Create New Account") },
        text = {
            AccountDialogContent(
                accountState = accountState,
                categories = categories,
                modifier = Modifier.onEnterKeyDown(submit),
                nameFocusRequester = nameFocusRequester,
                onNameSubmit = submit,
            ) {
                AccountOwnersSection(
                    people = people,
                    selectedOwnerIds = selectedOwnerIds,
                    isSaving = accountState.isSaving,
                    onSelectionChange = { selectedOwnerIds = it },
                    personAttributeRepository = personAttributeRepository,
                    attributeTypeRepository = attributeTypeRepository,
                )

                accountState.errorMessage?.let { error -> ErrorMessageText(error) }
            }
        },
        confirmButton = {
            LoadingTextButton(
                onClick = submit,
                enabled = !accountState.isSaving,
                loading = accountState.isSaving,
                label = "Create",
            )
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !accountState.isSaving,
            ) {
                Text("Cancel")
            }
        },
    )

    if (accountState.showCreateCategoryDialog) {
        CreateCategoryDialog(
            categoryRepository = categoryRepository,
            onCategoryCreated = accountState::selectCreatedCategory,
            onDismiss = { accountState.showCreateCategoryDialog = false },
        )
    }
}
