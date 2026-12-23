package com.moneymanager.screens.checks

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.checks.BalancePage
import com.moneymanager.pages.checks.BreakRow
import com.moneymanager.pages.checks.BreakView
import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.checks.StatedBalance
import com.moneymanager.pages.frame.BalanceCheckRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.VerdictLine
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextAction

/** How many of a break's payments are shown at each end, before the rest are asked for. */
private const val AT_EACH_END = 10

/** The statement balances of one account: until when it agrees, and each place where it stops. */
@Composable
internal fun PaneScope.BalancePane(
    pages: ChecksPages,
    ref: BalanceCheckRef,
) {
    val result by read(pages, ref) { pages.balance(ref) }
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("Nothing states this balance any more", back = back)
        } else {
            Balance(page)
        }
    }
}

@Composable
private fun PaneScope.Balance(page: BalancePage) {
    var agreeingOpen by rememberSaveable(page.title) { mutableStateOf(false) }
    var unfolded by rememberSaveable(page.title) { mutableStateOf(emptyList<Int>()) }
    val account = page.account
    val actions =
        listOfNotNull(account?.let { PageAction("See the account") { open(AccountRef(it)) } })
    DetailPage(
        page.title,
        back = back,
        actions = actions,
        verdict = page.verdict.map { VerdictLine(it.standing, it.says) },
    ) {
        page.breaks.forEachIndexed { index, broken ->
            breakItems(this@Balance, index, broken, index in unfolded) { unfolded = unfolded + index }
        }
        item("agreeing") {
            val words =
                if (page.agreeing.size == 1) "1 statement balance agrees" else "${page.agreeing.size} statement balances agree"
            Folded(words, agreeingOpen, { agreeingOpen = it }, Modifier.padding(top = 14.dp), named = true) {
                page.agreeing.forEach { StatedRow(it) }
            }
        }
    }
}

private fun LazyListScope.breakItems(
    scope: PaneScope,
    index: Int,
    broken: BreakView,
    whole: Boolean,
    showAll: () -> Unit,
) {
    item("break $index") {
        Section("Between these two", Modifier.padding(top = 14.dp), broken.says) { scope.StatedRow(broken.from) }
    }
    val rows = broken.rows
    val cut = if (whole || rows.size <= AT_EACH_END * 2) rows else rows.take(AT_EACH_END)
    items(cut.size, { "row $index ${cut[it].leg}" }) { scope.Payment(cut[it]) }
    if (cut.size < rows.size) {
        val last = rows.takeLast(AT_EACH_END)
        item("more $index") { TextAction(PageAction("${rows.size - cut.size - last.size} more between them", run = showAll)) }
        items(last.size, { "row $index ${last[it].leg}" }) { scope.Payment(last[it]) }
    }
    if (rows.isEmpty()) item("no rows $index") { Empty("Nothing of ours is in these days") }
    item("to $index") { scope.StatedRow(broken.to) }
    item("could be $index") {
        Section("What it could be", Modifier.padding(top = 10.dp)) {
            if (broken.findings.isEmpty()) Remark("Nothing explains it by itself")
            broken.findings.forEach { finding ->
                val ref = finding.ref
                if (ref == null) {
                    Remark(finding.says, Modifier.padding(vertical = 6.dp))
                } else {
                    LinkRow(finding.says, { scope.open(ref) })
                }
            }
            TextAction(PageAction("Add a file") { scope.goTo(Place.SOURCES) })
        }
    }
}

@Composable
private fun PaneScope.StatedRow(stated: StatedBalance) {
    val source = stated.source
    ListRow(
        stated.title,
        amounts = listOf(stated.balance),
        onClick = source?.let { { open(SourceRef(it)) } },
    )
}

@Composable
private fun PaneScope.Payment(row: BreakRow) {
    ListRow(
        row.description,
        date = row.date,
        amounts = listOf(row.amount),
        after = row.after,
        chosen = chosen == TransactionRef(row.transaction, row.leg),
        onClick = { open(TransactionRef(row.transaction, row.leg)) },
    )
}
