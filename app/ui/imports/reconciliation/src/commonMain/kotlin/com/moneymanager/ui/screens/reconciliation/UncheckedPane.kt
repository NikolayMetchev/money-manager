package com.moneymanager.ui.screens.reconciliation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** Our accounts that no statement gives a balance for, so that silence isn't taken for agreement. */
@Composable
internal fun PaneScope.UncheckedPane(pages: ChecksPages) {
    val result by readCached("imports.reconciliation.unchecked", pages, people) { pages.unchecked(people) }
    ReadContent(result) { accounts ->
        DetailPage("Nothing to check", back = back) {
            if (accounts.isEmpty()) item("none") { Empty("Every account of yours has a statement balance") }
            items(accounts.size, { "account $it" }) { index ->
                val line = accounts[index]
                ListRow(line.title, about = line.about, onClick = line.ref?.let { { open(it) } })
            }
        }
    }
}
