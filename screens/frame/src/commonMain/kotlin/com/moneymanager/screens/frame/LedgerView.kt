package com.moneymanager.screens.frame

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.pages.ledger.LineEvidence
import com.moneymanager.pages.ledger.TransactionSummary
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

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
                item { TextAction(PageAction("Back to accounts") { account = null }) }
                item { PageHeading(selectedAccount) }
                items(rows.size) { index ->
                    val row = rows[index]
                    ListRow((listOf(row.date) + row.descriptions).joinToString(" · "), onClick = { transaction = row })
                }
            }
        }

        else -> {
            val accounts by produceState(emptyList(), pages) { value = pages.accounts() }
            LedgerList {
                item { PageHeading("Accounts") }
                if (accounts.isEmpty()) item { Empty("No imported transactions") }
                items(accounts.size) { index ->
                    val balance = accounts[index]
                    ListRow(
                        balance.account,
                        amounts = listOf(figure(balance.amount, balance.asset, signs = Signs.BALANCE)),
                        onClick = { account = balance.account },
                    )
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
        item { TextAction(PageAction("Back to transactions", run = back)) }
        item { PageHeading(transaction.date) }
        items(transaction.descriptions.size) { Words(transaction.descriptions[it]) }
        items(legs.size) { index ->
            val leg = legs[index]
            ListRow(
                leg.account,
                about = "Why?",
                amounts = listOf(figure(BigDecimal(leg.amount), leg.asset)),
                onClick = { openWhy(leg.id) },
            )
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
        item { TextAction(PageAction("Back to transaction", run = back)) }
        item { PageHeading("Why") }
        items(evidence.size) { Evidence(evidence[it]) }
    }
}

@Composable
private fun Evidence(line: LineEvidence) {
    Words("${line.file} · ${line.description}", style = Theme.type.heading)
    for (row in line.rows) {
        Words("Row ${row.row + 1}", style = Theme.type.small, color = Theme.colours.quiet)
        for (cell in row.cells) {
            Words(
                "Column ${cell.column + 1}: ${cell.value}",
                color = if (cell.marked) Theme.colours.accent else Theme.colours.ink,
                style = if (cell.marked) Theme.type.name else Theme.type.body,
            )
        }
    }
}

@Composable
private fun LedgerList(content: LazyListScope.() -> Unit) {
    LazyColumn(
        Modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
