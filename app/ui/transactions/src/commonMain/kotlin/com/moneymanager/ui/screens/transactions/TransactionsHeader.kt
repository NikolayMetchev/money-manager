package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.Asset
import com.moneymanager.domain.model.AssetId
import com.moneymanager.ui.components.DateRangeFilterFields

/** The account's name, with the way back and the way into its settings. */
@Composable
internal fun TransactionsTitleRow(
    account: Account?,
    onBack: () -> Unit,
    onEditAccount: (Account) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack, modifier = Modifier.testTag("accountTransactionsBack")) {
            Text("← Back")
        }
        Text(
            text = account?.name ?: "Account",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
        )
        account?.let {
            IconButton(onClick = { onEditAccount(it) }) {
                Text("⚙️")
            }
        }
    }
}

/** Which of the account's transactions are listed: excluded ones, one asset's, a period's. */
@Composable
internal fun TransactionsFilters(
    accountAssets: List<Asset>,
    showExcludedState: MutableState<Boolean>,
    selectedAssetState: MutableState<AssetId?>,
    dateRangeState: MutableState<TransactionDateRange>,
    showDatesState: MutableState<Boolean>,
    onRangeChosen: () -> Unit,
) {
    var showExcluded by showExcludedState
    var selectedAssetId by selectedAssetState
    var dateRange by dateRangeState
    var showDates by showDatesState
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Checkbox(
            checked = showExcluded,
            onCheckedChange = { showExcluded = it },
        )
        Text(
            text = "Show excluded",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.clickable { showExcluded = !showExcluded },
        )
        IconButton(
            onClick = { showDates = !showDates },
            modifier =
                Modifier.semantics {
                    contentDescription = "Filter transactions by date"
                },
        ) {
            Text("\uD83D\uDCC5", style = MaterialTheme.typography.bodyLarge)
        }
        AssetFilterDropdown(
            assets = accountAssets,
            selectedAssetId = selectedAssetId?.id,
            onSelected = { selectedAssetId = it?.id },
        )
    }

    if (showDates || dateRange.isActive) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DateRangeFilterFields(
                from = dateRange.from,
                to = dateRange.to,
                onFromChange = {
                    onRangeChosen()
                    dateRange = dateRange.copy(from = it)
                },
                onToChange = {
                    onRangeChosen()
                    dateRange = dateRange.copy(to = it)
                },
                fromLabel = "Transactions from (date)",
                toLabel = "Transactions to (date)",
            )
        }
    }
}
