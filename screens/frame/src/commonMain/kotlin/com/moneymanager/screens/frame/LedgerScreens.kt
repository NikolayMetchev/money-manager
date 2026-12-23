package com.moneymanager.screens.frame

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.leftOutByPerson
import com.moneymanager.pages.ledger.LedgerAccount
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.pages.ledger.LedgerTransaction
import com.moneymanager.pages.ledger.LedgerWhy
import com.moneymanager.pages.ledger.LineEvidence
import com.moneymanager.pages.ledger.TransactionSummary
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** The plain pages of the first slice: accounts, their transactions and why, until each place has its own. */
class LedgerScreens(
    private val pages: LedgerPages,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.ACCOUNTS) ({ AccountList(pages) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is LedgerAccount -> ({ TransactionList(pages, ref.account) })
            is LedgerTransaction -> ({ TransactionPage(pages, ref.transaction) })
            is LedgerWhy -> ({ WhyPage(pages, ref.leg) })
            else -> null
        }
}

@Composable
private fun PaneScope.AccountList(pages: LedgerPages) {
    val result by read(pages, people) { pages.accountBalances(people) }
    ReadContent(result) { balances ->
        LedgerList {
            item { PageHeading("Accounts") }
            val leftOut = leftOutByPerson(balances.ownerless, balances.othersOwned)
            items(leftOut.size) { Words(leftOut[it], color = Theme.colours.quiet) }
            if (balances.rows.isEmpty()) item { Empty("No imported transactions") }
            items(balances.rows.size) { index ->
                val balance = balances.rows[index]
                ListRow(
                    balance.account,
                    amounts = listOf(figure(balance.amount, balance.asset, signs = Signs.BALANCE)),
                    chosen = chosen == LedgerAccount(balance.account),
                    onClick = { open(LedgerAccount(balance.account)) },
                )
            }
        }
    }
}

@Composable
private fun PaneScope.TransactionList(
    pages: LedgerPages,
    account: String,
) {
    val result by read(pages, account) { pages.transactions(account) }
    ReadContent(result) { rows ->
        LedgerList {
            item { PageHeading(account, back = back) }
            items(rows.size) { index ->
                val row = rows[index]
                ListRow(
                    (listOf(row.date) + row.descriptions).joinToString(" · "),
                    chosen = chosen == LedgerTransaction(row),
                    onClick = { open(LedgerTransaction(row)) },
                )
            }
        }
    }
}

@Composable
private fun PaneScope.TransactionPage(
    pages: LedgerPages,
    transaction: TransactionSummary,
) {
    val result by read(pages, transaction.id) { pages.legs(transaction.id) }
    ReadContent(result) { legs ->
        LedgerList {
            item { PageHeading(transaction.date, back = back) }
            items(transaction.descriptions.size) { Words(transaction.descriptions[it]) }
            items(legs.size) { index ->
                val leg = legs[index]
                ListRow(
                    leg.account,
                    about = "Why?",
                    amounts = listOf(figure(BigDecimal(leg.amount), leg.asset)),
                    chosen = chosen == LedgerWhy(leg.id),
                    onClick = { open(LedgerWhy(leg.id)) },
                )
            }
        }
    }
}

@Composable
private fun PaneScope.WhyPage(
    pages: LedgerPages,
    leg: Long,
) {
    val result by read(pages, leg) { pages.why(leg) }
    ReadContent(result) { evidence ->
        LedgerList {
            item { PageHeading("Why", back = back) }
            items(evidence.size) { Evidence(evidence[it]) }
        }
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
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
