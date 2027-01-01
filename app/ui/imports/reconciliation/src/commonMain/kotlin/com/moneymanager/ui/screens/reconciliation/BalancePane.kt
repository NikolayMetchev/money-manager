package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.checks.AGREEING_PART
import com.moneymanager.presenter.checks.BETWEEN_PART
import com.moneymanager.presenter.checks.BalancePage
import com.moneymanager.presenter.checks.BalanceShown
import com.moneymanager.presenter.checks.BreakRow
import com.moneymanager.presenter.checks.BreakView
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.StatedBalance
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** The statement balances of one account: until when it agrees, and each place where it stops. */
@Composable
internal fun PaneScope.BalancePane(
    pages: ChecksPages,
    ref: BalanceCheckRef,
) {
    var shown by remember(ref) { mutableStateOf(BalanceShown()) }
    val result by readCached("imports.reconciliation.balance", pages, ref, shown) { pages.balance(ref, shown) }
    val asking = rememberAsking(ref)
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("Nothing states this balance any more", back = back)
        } else {
            Balance(pages, page, asking, shown) { shown = it }
        }
    }
}

@Composable
private fun PaneScope.Balance(
    pages: ChecksPages,
    page: BalancePage,
    asking: Asking,
    shown: BalanceShown,
    show: (BalanceShown) -> Unit,
) {
    var correcting by rememberSaveable(page.title) { mutableStateOf<Long?>(null) }
    val correction =
        Correction(correcting, { correcting = it }) { line, typed ->
            asking.ask(onSaved = { correcting = null }) { pages.correctBalance(line, typed) }
        }
    var agreeingOpen by rememberSaveable(page.title) { mutableStateOf(false) }
    val account = page.account
    val actions =
        listOfNotNull(account?.let { PageAction("See the account") { open(AccountRef(it)) } })
    DetailPage(
        page.title,
        back = back,
        actions = actions,
        verdict = page.verdict.map { VerdictLine(it.standing, it.says) },
    ) {
        page.breaks.forEach { broken ->
            breakItems(this@Balance, broken, correction) {
                val more = (shown.between[broken.key] ?: 0) + BETWEEN_PART
                show(shown.copy(between = shown.between + (broken.key to more)))
            }
        }
        val words =
            when {
                page.unreconciled -> counted(page.agreeingCount, "unreconciled statement balance")
                page.agreeingCount == 1 -> "1 statement balance agrees"
                else -> "${page.agreeingCount} statement balances agree"
            }
        item("agreeing") {
            Folded(words, agreeingOpen, { agreeingOpen = it }, Modifier.padding(top = 14.dp), named = true) {}
        }
        if (agreeingOpen) {
            items(page.agreeing.size, { "agreeing $it" }) { StatedRow(page.agreeing[it], correction) }
            val left = page.agreeingCount - page.agreeing.size
            if (left > 0) {
                item("more agreeing") {
                    TextAction(PageAction("$left older ones") { show(shown.copy(agreeing = shown.agreeing + AGREEING_PART)) })
                }
            }
        }
    }
}

private fun LazyListScope.breakItems(
    scope: PaneScope,
    broken: BreakView,
    correction: Correction,
    showMore: () -> Unit,
) {
    val key = broken.key
    item("break $key") {
        Section("Between these two", Modifier.padding(top = 14.dp), broken.says) { scope.StatedRow(broken.from, correction) }
    }
    items(broken.rows.size, { "row $key ${broken.rows[it].leg}" }) { scope.Payment(broken.rows[it]) }
    if (broken.between > 0) {
        item("more $key") { TextAction(PageAction("${broken.between} more between them", run = showMore)) }
    }
    items(broken.last.size, { "row $key ${broken.last[it].leg}" }) { scope.Payment(broken.last[it]) }
    if (broken.rows.isEmpty()) item("no rows $key") { Empty("Nothing of ours is in these days") }
    item("to $key") { scope.StatedRow(broken.to, correction) }
    item("could be $key") {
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                broken.add?.let { form ->
                    TextAction(PageAction("Add a payment", writes = true) { scope.open(AddPaymentRef(form)) })
                }
                TextAction(PageAction("Add a file") { scope.goTo(Place.SOURCES) })
            }
        }
    }
}

/** Which statement balance is being corrected, and what saves it. */
private class Correction(
    val line: Long?,
    val start: (Long?) -> Unit,
    val save: (Long, String) -> Unit,
)

@Composable
private fun PaneScope.StatedRow(
    stated: StatedBalance,
    correction: Correction,
) {
    val line = stated.line
    ListRow(
        stated.title,
        amounts = listOf(stated.balance),
        onClick = line?.let { { open(SourcePlaceRef(null, it)) } },
    )
    val typed = stated.typed ?: return
    if (line == null) return
    if (correction.line != line) {
        TextAction(PageAction("Correct this balance", writes = true) { correction.start(line) })
        return
    }
    var text by rememberSaveable(line) { mutableStateOf(typed) }
    Form(PageAction("Save", text != typed, writes = true) { correction.save(line, text) }, { correction.start(null) }) {
        TextInput(text, { text = it }, "The balance that it says")
    }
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
