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
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.frame.leftOutByPerson
import com.moneymanager.pages.ledger.LedgerAccount
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import com.moneymanager.screens.parts.DetailPage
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
        DetailPage(account, back = back) {
            items(rows.size) { index ->
                val row = rows[index]
                ListRow(
                    (listOf(row.date) + row.descriptions).joinToString(" · "),
                    chosen = chosen == TransactionRef(row.id),
                    onClick = { open(TransactionRef(row.id)) },
                )
            }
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
