package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.reconciliation.CopyPlan
import com.moneymanager.ui.components.AccountPicker
import com.moneymanager.ui.components.CreateAccountDialog

/** Test tag of the chooser a copy shows for an account no link decides. */
internal const val COPY_ACCOUNT_CHOOSER_TAG = "copy-account-chooser"

/** Everything [CopyAccountChooser] reads, gathered once per source so the dialogs only say what they need chosen. */
internal class CopyAccountChoices(
    val sourceName: String,
    val accountRepository: AccountReadRepository,
    val categoryRepository: CategoryReadRepository,
    val personRepository: PersonReadRepository,
    val existingNames: Set<String>,
    val isReal: (Account) -> Boolean,
)

/**
 * Asks where a copy lands for [need], a shadow account no link decides (the source's "External"): an existing real
 * account, or a new one, prefilled with the shadow account's name less the source's. [rows] says how many rows wait on
 * it, in a bulk copy.
 */
@Composable
internal fun CopyAccountChooser(
    need: CopyPlan.NeedsAccount,
    selected: AccountId?,
    choices: CopyAccountChoices,
    onChosen: (AccountId) -> Unit,
    rows: Int? = null,
) {
    var creating by remember { mutableStateOf(false) }
    Column(modifier = Modifier.testTag(COPY_ACCOUNT_CHOOSER_TAG)) {
        Text(
            "${need.name} stands for no Money Manager account" + (rows?.let { " ($it ${if (it == 1) "row" else "rows"})" }.orEmpty()) +
                ". Choose the account its side of the copy goes to:",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.width(320.dp)) {
                AccountPicker(
                    selectedAccountId = selected,
                    onAccountSelected = onChosen,
                    label = "Existing account",
                    accountRepository = choices.accountRepository,
                    categoryRepository = choices.categoryRepository,
                    personRepository = choices.personRepository,
                    accountFilter = choices.isReal,
                )
            }
            TextButton(onClick = { creating = true }) { Text("Create new account") }
        }
    }
    if (creating) {
        CreateAccountDialog(
            categoryRepository = choices.categoryRepository,
            personRepository = choices.personRepository,
            onDismiss = { creating = false },
            onAccountCreated = {
                creating = false
                onChosen(it)
            },
            initialName = need.name.withoutSourcePrefix(choices.sourceName),
            existingNames = choices.existingNames,
        )
    }
}

/** "Koinly: External" → "External": a shadow account's name as a real account would carry it. */
internal fun String.withoutSourcePrefix(sourceName: String): String = removePrefix(sourceName).trimStart(':', '·', ' ').ifBlank { this }
