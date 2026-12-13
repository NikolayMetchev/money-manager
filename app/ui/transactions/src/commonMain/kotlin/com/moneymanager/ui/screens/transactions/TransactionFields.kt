package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.ui.components.AccountPicker
import com.moneymanager.ui.components.AssetPicker
import com.moneymanager.ui.components.CurrencyPicker
import com.moneymanager.ui.components.DateTimePickerField
import com.moneymanager.ui.util.onEnterKeyDown
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** The fields of a transaction, from its accounts to whether it counts towards balances. */
@Composable
internal fun TransactionFields(
    form: TransactionFormState,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    currencyRepository: CurrencyReadRepository,
    cryptoRepository: CryptoReadRepository?,
    submit: () -> Unit,
) {
    // Source Account Picker
    AccountPicker(
        selectedAccountId = form.sourceAccountId,
        onAccountSelected = {
            form.sourceAccountId = it
            form.sourceError = false
        },
        label = "From Account",
        accountRepository = accountRepository,
        categoryRepository = categoryRepository,
        personRepository = personRepository,
        enabled = !form.isSaving,
        excludeAccountId = form.targetAccountId,
        isError = form.sourceError,
        focusRequester = form.sourceFocusRequester,
        onSubmit = submit,
    )

    // Target Account Picker
    AccountPicker(
        selectedAccountId = form.targetAccountId,
        onAccountSelected = {
            form.targetAccountId = it
            form.targetError = false
        },
        label = "To Account",
        accountRepository = accountRepository,
        categoryRepository = categoryRepository,
        personRepository = personRepository,
        enabled = !form.isSaving,
        excludeAccountId = form.sourceAccountId,
        isError = form.targetError,
        focusRequester = form.targetFocusRequester,
        onSubmit = submit,
    )

    // Currency Picker
    if (cryptoRepository != null) {
        AssetPicker(
            selectedAssetId = form.currencyId,
            onAssetSelected = {
                form.selectedAsset = it
                form.currencyError = false
            },
            label = "Currency",
            currencyRepository = currencyRepository,
            cryptoRepository = cryptoRepository,
            enabled = !form.isSaving,
            isError = form.currencyError,
            focusRequester = form.currencyFocusRequester,
            onSubmit = submit,
        )
    } else {
        CurrencyPicker(
            selectedCurrencyId = form.currencyId?.let { CurrencyId(it.id) },
            onCurrencySelected = {
                form.selectedAsset = null
                form.pickedAssetId = it
                form.currencyError = false
            },
            label = "Currency",
            currencyRepository = currencyRepository,
            enabled = !form.isSaving,
            isError = form.currencyError,
            focusRequester = form.currencyFocusRequester,
            onSubmit = submit,
        )
    }

    DateTimePickerField(
        value = LocalDateTime(form.selectedDate, LocalTime(form.selectedHour, form.selectedMinute)),
        onValueChange = {
            form.selectedDate = it.date
            form.selectedHour = it.hour
            form.selectedMinute = it.minute
        },
        enabled = !form.isSaving,
    )

    // Amount Input
    OutlinedTextField(
        value = form.amount,
        onValueChange = {
            form.amount = it
            form.amountError = false
        },
        label = { Text("Amount") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth().focusRequester(form.amountFocusRequester).onEnterKeyDown(submit),
        singleLine = true,
        enabled = !form.isSaving,
        isError = form.amountError,
    )

    // Description Input
    OutlinedTextField(
        value = form.description,
        onValueChange = {
            form.description = it
            form.descriptionError = false
        },
        label = { Text("Description") },
        modifier = Modifier.fillMaxWidth().focusRequester(form.descriptionFocusRequester).onEnterKeyDown(submit),
        singleLine = true,
        enabled = !form.isSaving,
        isError = form.descriptionError,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
    )

    // Excluded toggle
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = form.isExcluded,
                onCheckedChange = { form.isExcluded = it },
                enabled = !form.isSaving,
            )
            Text(
                text = "Excluded from balances",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (form.isExcluded) {
            OutlinedTextField(
                value = form.excludeReason,
                onValueChange = { form.excludeReason = it },
                label = { Text("Reason") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !form.isSaving,
            )
        }
    }
}
