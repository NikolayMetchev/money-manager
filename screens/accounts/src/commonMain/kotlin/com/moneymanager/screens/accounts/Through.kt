package com.moneymanager.screens.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.accounts.ThroughRef
import com.moneymanager.pages.accounts.through
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Remark

/** The payments of others that went through an account. They don't change what it holds, so they aren't in its own list. */
@Composable
internal fun PaneScope.ThroughPane(
    pages: AccountsPages,
    ref: ThroughRef,
) {
    val result by read(pages, ref) { pages.through(ref.account) }
    ReadContent(result) { through ->
        if (through == null) {
            DetailPage("This account is gone", back = back)
        } else {
            DetailPage(through.title, facts = listOf("Payments of others that went through it"), back = back) {
                if (through.lines.isEmpty()) item("none") { Empty("No payments") }
                items(through.lines.size, { through.lines[it].transaction }) { index ->
                    val line = through.lines[index]
                    ListRow(
                        line.name,
                        date = line.day,
                        amounts = line.amounts,
                        struck = line.struck,
                        chosen = chosen == TransactionRef(line.transaction),
                        onClick = { open(TransactionRef(line.transaction)) },
                    )
                }
                if (through.count > through.lines.size) {
                    item("more") { Remark("The newest ${through.lines.size} of ${through.count} are listed") }
                }
            }
        }
    }
}
