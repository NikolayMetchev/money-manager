package com.moneymanager.screens.frame

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.pages.ledger.LineEvidence
import com.moneymanager.pages.ledger.TransactionSummary

@Composable
internal fun LedgerView(pages: LedgerPages) {
    var account by remember { mutableStateOf<String?>(null) }
    var transaction by remember { mutableStateOf<TransactionSummary?>(null) }
    var leg by remember { mutableStateOf<Long?>(null) }
    val selectedAccount = account
    val selectedTransaction = transaction
    val selectedLeg = leg
    when {
        selectedLeg != null -> {
            WhyPage(pages, selectedLeg) { leg = null }
        }

        selectedTransaction != null -> {
            TransactionPage(pages, selectedTransaction, { transaction = null }) { leg = it }
        }

        selectedAccount != null -> {
            val rows by produceState(emptyList(), pages, selectedAccount) { value = pages.transactions(selectedAccount) }
            LedgerList {
                item { TextButton(onClick = { account = null }) { Text("Back to accounts") } }
                item { PageTitle(selectedAccount) }
                items(rows.size) { index ->
                    val row = rows[index]
                    TextButton(onClick = { transaction = row }) { Text((listOf(row.date) + row.descriptions).joinToString(" · ")) }
                }
            }
        }

        else -> {
            val accounts by produceState(emptyList(), pages) { value = pages.accounts() }
            LedgerList {
                item { PageTitle("Accounts") }
                if (accounts.isEmpty()) item { Text("No imported transactions") }
                items(accounts.size) { index ->
                    val balance = accounts[index]
                    TextButton(onClick = { account = balance.account }) {
                        Text("${balance.account} · ${balance.amount} ${balance.asset}")
                    }
                }
            }
        }
    }
}

@Composable
private fun TransactionPage(
    pages: LedgerPages,
    transaction: TransactionSummary,
    back: () -> Unit,
    openWhy: (Long) -> Unit,
) {
    val legs by produceState(emptyList(), pages, transaction.id) { value = pages.legs(transaction.id) }
    LedgerList {
        item { TextButton(onClick = back) { Text("Back to transactions") } }
        item { PageTitle(transaction.date) }
        items(transaction.descriptions.size) { Text(transaction.descriptions[it]) }
        items(legs.size) { index ->
            val leg = legs[index]
            TextButton(onClick = { openWhy(leg.id) }) { Text("${leg.account} · ${leg.amount} ${leg.asset} · Why?") }
        }
    }
}

@Composable
private fun WhyPage(
    pages: LedgerPages,
    leg: Long,
    back: () -> Unit,
) {
    val evidence by produceState(emptyList(), pages, leg) { value = pages.why(leg) }
    LedgerList {
        item { TextButton(onClick = back) { Text("Back to transaction") } }
        item { PageTitle("Why") }
        items(evidence.size) { Evidence(evidence[it]) }
    }
}

@Composable
private fun Evidence(line: LineEvidence) {
    Text("${line.file} · ${line.description}", style = MaterialTheme.typography.titleMedium)
    for (row in line.rows) {
        Text("Row ${row.row + 1}")
        for (cell in row.cells) {
            Text(
                text = "Column ${cell.column + 1}: ${cell.value}",
                color = if (cell.marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                style = if (cell.marked) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun PageTitle(title: String) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
}

@Composable
private fun LedgerList(content: LazyListScope.() -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}
