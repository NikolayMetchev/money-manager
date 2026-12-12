@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling

/**
 * A reusable currency picker component with search and inline currency creation.
 *
 * Features:
 * - Fetches currencies from repository (auto-updates when currencies change)
 * - Searchable dropdown with type-to-filter (by code or name)
 * - "Create New Currency" option at top of dropdown
 *
 * @param selectedCurrencyId The currently selected currency ID, or null if none selected
 * @param onCurrencySelected Callback invoked when a currency is selected
 * @param label The label text displayed on the dropdown
 * @param currencyRepository Repository to fetch currencies
 * @param modifier Optional modifier for the component
 * @param enabled Whether the picker is enabled
 * @param placeholder Placeholder text shown when dropdown is expanded
 * @param isError Whether to show error state (red outline)
 */
@Composable
fun CurrencyPicker(
    selectedCurrencyId: CurrencyId?,
    onCurrencySelected: (CurrencyId) -> Unit,
    label: String,
    currencyRepository: CurrencyReadRepository,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String = "Type to search...",
    isError: Boolean = false,
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
) {
    val currencies by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        currencyRepository.getAllCurrencies()
    }

    var showCreateCurrencyDialog by remember { mutableStateOf(false) }

    SearchableDropdown(
        selectedText = currencies.find { it.id == selectedCurrencyId }?.let { "${it.code} - ${it.name}" }.orEmpty(),
        label = label,
        rows = { query ->
            DropdownRows(
                pinned = listOf(DropdownRow("+ Create New Currency") { showCreateCurrencyDialog = true }),
                options =
                    currencies
                        .filter { matchesQuery(query, it.code, it.name) }
                        .map { currency ->
                            DropdownRow("${currency.code} - ${currency.name}") { onCurrencySelected(currency.id) }
                        },
            )
        },
        modifier = modifier,
        enabled = enabled,
        isError = isError,
        placeholder = placeholder,
        focusRequester = focusRequester,
        onSubmit = onSubmit,
    )

    if (showCreateCurrencyDialog) {
        CreateCurrencyDialog(
            onCurrencyCreated = { currencyId ->
                onCurrencySelected(currencyId)
                showCreateCurrencyDialog = false
            },
            onDismiss = { showCreateCurrencyDialog = false },
        )
    }
}
