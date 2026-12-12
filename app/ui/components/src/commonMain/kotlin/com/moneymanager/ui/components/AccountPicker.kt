@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling

/**
 * A reusable account picker component with search and inline account creation.
 *
 * Features:
 * - Fetches accounts from repository (auto-updates when accounts change)
 * - Searchable dropdown with type-to-filter
 * - "Create New Account" option at top of dropdown
 * - Optional account exclusion (e.g., to prevent selecting same source and target)
 *
 * @param selectedAccountId The currently selected account ID, or null if none selected
 * @param onAccountSelected Callback invoked when an account is selected
 * @param label The label text displayed on the dropdown
 * @param accountRepository Repository to fetch accounts and create new ones
 * @param categoryRepository Repository needed for account creation (accounts have categories)
 * @param personRepository Repository needed for account creation (accounts can have owners)
 * @param enabled Whether the picker is enabled
 * @param excludeAccountId Optional account ID to exclude from the list (e.g., the other account in a transfer)
 * @param isError Whether to show error state (red outline)
 * @param accountFilter Restricts which existing accounts are offered (e.g. only real, non-shadow accounts)
 */
@Composable
fun AccountPicker(
    selectedAccountId: AccountId?,
    onAccountSelected: (AccountId) -> Unit,
    label: String,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    enabled: Boolean = true,
    excludeAccountId: AccountId? = null,
    isError: Boolean = false,
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
    accountFilter: (Account) -> Boolean = { true },
) {
    val accounts by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        accountRepository.getAllAccounts()
    }

    // Shadow accounts hold a reconciliation source's copy of the data (e.g. Koinly's), not real money, so
    // they're hidden by default; the tickbox in the menu brings them back.
    val shadowAccountIds: Set<AccountId> by produceState(emptySet(), accounts) {
        value = accountRepository.getAccountIdsByAttribute(WellKnownIds.ACCOUNT_RECONCILIATION_SOURCE_ATTR_TYPE_ID)
    }
    var hideShadowAccounts by remember { mutableStateOf(true) }
    var showCreateAccountDialog by remember { mutableStateOf(false) }
    // The name to pre-fill the create dialog with (the substring the user typed, if any).
    var createAccountInitialName by remember { mutableStateOf("") }

    SearchableDropdown(
        // Use a non-empty placeholder so tests can click on it (similar to "Uncategorized" in category dropdown)
        selectedText = accounts.find { it.id == selectedAccountId }?.name ?: "Select...",
        label = label,
        rows = { query ->
            val trimmedQuery = query.trim()
            val create =
                DropdownRow(if (trimmedQuery.isNotEmpty()) "+ Create \"$trimmedQuery\"" else "+ Create New Account") {
                    // Pre-fill the create dialog with whatever the user typed so a not-found name
                    // becomes a one-click new account.
                    createAccountInitialName = trimmedQuery
                    showCreateAccountDialog = true
                }
            // Only where it does something: the caller's own filter may already drop every shadow account.
            val shadowToggle =
                DropdownRow("Hide reconciliation accounts", checked = hideShadowAccounts, closesMenu = false) {
                    hideShadowAccounts = !hideShadowAccounts
                }.takeIf {
                    accounts.any { account ->
                        account.id in shadowAccountIds && account.id != excludeAccountId && accountFilter(account)
                    }
                }
            DropdownRows(
                pinned = listOfNotNull(create, shadowToggle),
                options =
                    accounts
                        .filter {
                            it.id != excludeAccountId &&
                                accountFilter(it) &&
                                !(hideShadowAccounts && it.id in shadowAccountIds) &&
                                matchesQuery(query, it.name)
                        }.map { account -> DropdownRow(account.name) { onAccountSelected(account.id) } },
            )
        },
        enabled = enabled,
        isError = isError,
        focusRequester = focusRequester,
        onSubmit = onSubmit,
    )

    if (showCreateAccountDialog) {
        CreateAccountDialog(
            categoryRepository = categoryRepository,
            personRepository = personRepository,
            initialName = createAccountInitialName,
            onDismiss = { showCreateAccountDialog = false },
            onAccountCreated = { accountId ->
                onAccountSelected(accountId)
            },
        )
    }
}
