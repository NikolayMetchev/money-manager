package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.setup.MergedLine
import com.moneymanager.presenter.setup.NameLine
import com.moneymanager.presenter.setup.Option
import com.moneymanager.presenter.setup.PaymentYear
import com.moneymanager.presenter.setup.PersonPage
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.ui.components.AmountPart
import com.moneymanager.ui.components.Answer
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.FoldedPart
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.LocalBackgroundAsking
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.why.EntityEvidence
import com.moneymanager.ui.screens.why.SaidRow

private enum class PersonDialog { RENAME, NAME, DETAIL, ACCOUNT, MERGE }

@Composable
internal fun PaneScope.PersonPane(
    pages: SetupPages,
    evidence: EntityEvidence,
    ref: PersonRef,
    runs: Runs?,
) {
    val result by read(pages, ref) { pages.people.page(ref.person) }
    val asking = rememberAsking(ref)
    val background = LocalBackgroundAsking.current ?: asking
    val run = runs?.state?.collectAsState()?.value
    var dialog by remember(ref) { mutableStateOf<PersonDialog?>(null) }
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("There is no such person any more", back = back, history = with(evidence) { historyOf(ref.person) })
            return@ReadContent
        }
        val id = page.id
        DetailPage(
            page.name,
            facts = listOfNotNull(page.since.ifEmpty { null }, "A favourite".takeIf { page.favourite }),
            actions =
                listOf(
                    PageAction(if (page.favourite) "★ A favourite" else "☆ Make a favourite", writes = true) {
                        asking.ask { pages.people.favourite(id, !page.favourite) }
                    },
                    PageAction("Rename", writes = true) { dialog = PersonDialog.RENAME },
                ),
            back = back,
            answer = { PersonAnswer(page) },
            verdict = listOfNotNull(page.verdict?.let { VerdictLine(Standing.NOT_CHECKED, it) }),
            why = why(page.why),
            history = with(evidence) { historyOf(id) },
        ) {
            item("busy") { if (asking.busy) WorkingOut() }
            item("names") {
                Names(page.names, { dialog = PersonDialog.NAME }) { fact ->
                    asking.ask { pages.people.removeFact(id, fact) }
                }
            }
            details(page.details, { dialog = PersonDialog.DETAIL }) { detail ->
                asking.ask { pages.people.setDetail(id, detail.name, null) }
            }
            item("accounts") {
                Section("Accounts", Modifier.padding(top = 12.dp)) {
                    page.accounts.forEach { account ->
                        ListRow(
                            account.name,
                            about = account.about,
                            amounts = account.amounts,
                            chosen = chosen == account.ref,
                            onClick = { open(account.ref) },
                        )
                    }
                    if (runs != null) {
                        TextAction(
                            PageAction("Add one of theirs", run !is RunState.Working, writes = true) { dialog = PersonDialog.ACCOUNT },
                        )
                    }
                }
            }
            item("payments") { Payments(this@PersonPane, page) }
            mergedLines(page.merged) { decision -> asking.ask { pages.people.undoMerge(decision) } }
            item("actions") {
                Column(Modifier.padding(top = 14.dp)) {
                    TextAction(PageAction("Show only ${page.name}'s in the app") { showOnly(setOf(id)) })
                    TextAction(PageAction("Merge with…", !background.busy, writes = true) { dialog = PersonDialog.MERGE })
                    if (page.deletable) {
                        TextAction(PageAction("Delete", writes = true) { asking.ask(onSaved = ::close) { pages.people.delete(id) } })
                    }
                }
            }
        }
        dialog?.let { PersonDialogs(pages, page, it, asking, background, runs) { dialog = null } }
    }
}

@Composable
private fun PersonAnswer(page: PersonPage) {
    if (page.held.isNotEmpty()) {
        Answer(page.held, about = "in their accounts")
        return
    }
    if (page.paidTo.isEmpty() && page.received.isEmpty()) {
        Remark("No payments name them")
        return
    }
    Column {
        page.paidTo.forEach { AmountPart("Paid to ${page.name}", it) }
        page.received.forEach { AmountPart("Received", it) }
    }
}

@Composable
private fun Payments(
    scope: PaneScope,
    page: PersonPage,
) {
    if (page.years.isEmpty()) return
    Section("Payments between ${page.name} and us", Modifier.padding(top = 14.dp)) {
        page.years.forEachIndexed { index, year -> Year(scope, page.id, year, index == 0) }
    }
}

@Composable
private fun Year(
    scope: PaneScope,
    person: Long,
    year: PaymentYear,
    newest: Boolean,
) {
    var open by rememberSaveable(person, year.year) { mutableStateOf(newest) }
    val says =
        listOfNotNull(
            year.paid.takeIf { it.isNotEmpty() }?.let { paid -> "paid ${paid.joinToString { "${it.number} ${it.asset}" }}" },
            year.received.takeIf { it.isNotEmpty() }?.let { got -> "received ${got.joinToString { "${it.number} ${it.asset}" }}" },
        ).joinToString("  ·  ")
    Folded(year.year, open, { open = it }, says = says) {
        year.payments.forEach { payment ->
            ListRow(
                payment.who,
                about = payment.description,
                date = payment.date,
                amounts = listOf(payment.amount),
                onClick = { scope.open(TransactionRef(payment.transaction)) },
            )
        }
    }
}

@Composable
private fun PaneScope.PersonDialogs(
    pages: SetupPages,
    page: PersonPage,
    dialog: PersonDialog,
    asking: Asking,
    background: Asking,
    runs: Runs?,
    onClose: () -> Unit,
) {
    val result by read(pages, dialog) {
        when (dialog) {
            PersonDialog.ACCOUNT -> pages.people.accountsToOwn(page.id)
            PersonDialog.MERGE -> pages.people.others(page.id)
            else -> emptyList()
        }
    }
    val options: List<Option> = (result as? PageRead.Ready)?.value ?: return
    when (dialog) {
        PersonDialog.RENAME -> {
            TextDialog("Rename", "Name", "Rename", onClose, page.name) { name -> asking.ask { pages.people.rename(page.id, name) } }
        }

        PersonDialog.NAME -> {
            TextDialog("Add a name", "Another name of theirs", "Add", onClose) { name ->
                asking.ask { pages.people.addName(page.id, name) }
            }
        }

        PersonDialog.DETAIL -> {
            DetailDialog(onClose) { name, value -> asking.ask { pages.people.setDetail(page.id, name, value) } }
        }

        PersonDialog.ACCOUNT -> {
            ChooseDialog("Which account is theirs?", "Account", "Prepare report", options, onClose) { account ->
                if (account != null) {
                    runs?.review("Add ${page.name} as an owner of ${account.name}") {
                        pages.people.reviewOwnership(page.id, account.id)
                    }
                }
            }
        }

        PersonDialog.MERGE -> {
            ChooseDialog("Merge ${page.name} with", "Person", "Merge…", options, onClose) { other ->
                if (other != null) {
                    background.ask(title = "Merge ${other.name} into ${page.name}") { pages.people.merge(page.id, other.id) }
                }
            }
        }
    }
}

/** What names a thing and says what it owns, each with its sources. */
internal fun PaneScope.why(lines: List<NameLine>): FoldedPart =
    FoldedPart(if (lines.size == 1) "1 fact" else "${lines.size} facts") {
        lines.forEach { Named(it) }
    }

@Composable
private fun PaneScope.Named(line: NameLine) {
    SaidRow(line.value, listOf(line.kind, line.says).filter { it.isNotEmpty() }.joinToString("  ·  "), line.sources)
}

/** Names folded under what they are, each with who says it. */
@Composable
private fun PaneScope.Names(
    names: List<NameLine>,
    onAdd: () -> Unit,
    onRemove: (TypedFact) -> Unit,
) {
    var open by rememberSaveable("Also called") { mutableStateOf(false) }
    Column {
        if (names.isEmpty()) {
            Remark("No other names")
        } else {
            Folded("Also called", open, { open = it }, says = names.joinToString { it.value }) {
                names.forEach { line ->
                    Named(line)
                    line.fact?.let { fact -> TextAction(PageAction("Remove ${line.value}", writes = true) { onRemove(fact) }) }
                }
            }
        }
        TextAction(PageAction("Add a name", run = onAdd, writes = true))
    }
}

internal fun LazyListScope.mergedLines(
    merged: List<MergedLine>,
    onUndo: (Long) -> Unit,
) {
    merged.forEach { line ->
        item("merged ${line.decision}") {
            ListRow(line.name, about = line.says)
            TextAction(PageAction("Undo the merge of ${line.name}", writes = true) { onUndo(line.decision) })
        }
    }
}
