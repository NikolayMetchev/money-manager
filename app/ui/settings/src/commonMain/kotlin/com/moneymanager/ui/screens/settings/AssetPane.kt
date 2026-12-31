package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.setup.AssetPage
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.Holding
import com.moneymanager.presenter.setup.Option
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.transactions.TransactionListRef
import com.moneymanager.query.TransactionFilter
import com.moneymanager.ui.components.Answer
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.LocalBackgroundAsking
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.why.EntityEvidence
import com.moneymanager.ui.screens.why.SaidRow

/** The most decimals that an asset can be written with. */
private const val MOST_DECIMALS = 18

private enum class AssetDialog { RENAME, ADD, DETAIL, MERGE }

@Composable
internal fun PaneScope.AssetPane(
    pages: SetupPages,
    evidence: EntityEvidence,
    ref: AssetPageRef,
) {
    val result by readCached("settings.assets.page", pages, ref) { pages.assets.page(ref.asset) }
    val asking = rememberAsking(ref)
    // Merging takes long enough that nobody should have to stay on the page for it.
    val merging = LocalBackgroundAsking.current ?: asking
    var dialog by remember(ref) { mutableStateOf<AssetDialog?>(null) }
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("There is no such asset any more", back = back, history = with(evidence) { historyOf(ref.asset) })
            return@ReadContent
        }
        val id = page.id
        DetailPage(
            "${page.symbol} · ${page.name}",
            actions = listOf(PageAction("Rename", writes = true) { dialog = AssetDialog.RENAME }),
            back = back,
            answer = {
                Answer(listOf(page.held))
                Remark("There are no prices yet")
            },
            verdict = listOfNotNull(page.verdict?.let { VerdictLine(Standing.UNEXPLAINED, it) }),
            why = why(page.why),
            history = with(evidence) { historyOf(id) },
        ) {
            item("busy") { if (asking.busy) WorkingOut() }
            item("where") { Where(this@AssetPane, page) }
            item("names") {
                Section("Also known as", Modifier.padding(top = 14.dp)) {
                    page.names.forEach { line ->
                        with(this@AssetPane) {
                            SaidRow(line.value, listOf(line.kind, line.says).filter { it.isNotEmpty() }.joinToString("  ·  "), line.sources)
                        }
                        line.fact?.let { fact ->
                            TextAction(
                                PageAction("Remove ${line.value}", writes = true) { asking.ask { pages.assets.removeFact(id, fact) } },
                            )
                        }
                    }
                    TextAction(PageAction("Add a name or code", writes = true) { dialog = AssetDialog.ADD })
                }
            }
            item("choices") { Choices(pages, page, asking) }
            details(page.details, { dialog = AssetDialog.DETAIL }) { detail ->
                asking.ask { pages.assets.setDetail(id, detail.name, null) }
            }
            mergedLines(page.merged) { decision -> asking.ask { pages.assets.undoMerge(decision) } }
            item("actions") {
                Column(Modifier.padding(top = 14.dp)) {
                    TextAction(
                        PageAction("Its transactions") {
                            open(TransactionListRef(TransactionFilter(asset = AssetKey.Linked(id))))
                        },
                    )
                    TextAction(PageAction("Merge with…", !merging.busy, writes = true) { dialog = AssetDialog.MERGE })
                    if (page.deletable) {
                        TextAction(PageAction("Delete", writes = true) { asking.ask(onSaved = ::close) { pages.assets.delete(id) } })
                    }
                }
            }
        }
        dialog?.let { AssetDialogs(pages, page, it, asking, merging) { dialog = null } }
    }
}

@Composable
private fun Where(
    scope: PaneScope,
    page: AssetPage,
) {
    var open by rememberSaveable(page.id) { mutableStateOf(false) }

    @Composable
    fun row(holding: Holding) {
        ListRow(
            holding.account,
            about = holding.owners,
            amounts = listOf(holding.amount),
            chosen = scope.chosen == holding.ref,
            onClick = { scope.open(holding.ref) },
        )
    }
    if (page.holdings.isEmpty() && page.emptied.isEmpty()) return
    Section("Where") {
        page.holdings.forEach { row(it) }
        if (page.emptied.isNotEmpty()) {
            Folded("${page.emptied.size} that held it and now have none", open, { open = it }, named = true) {
                page.emptied.forEach { row(it) }
            }
        }
    }
}

@Composable
private fun Choices(
    pages: SetupPages,
    page: AssetPage,
    asking: Asking,
) {
    FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        PickerButton(
            "Shown as ${page.symbol}",
            {
                PickerRows(
                    page.symbols.map { symbol ->
                        PickerRow(symbol.value, symbol.type, marked = symbol.value == page.symbol) {
                            asking.ask { pages.assets.showAs(page.id, symbol) }
                        }
                    },
                )
            },
            writes = true,
        )
        KindButton(page.kind, writes = true) { kind -> asking.ask { pages.assets.setKind(page.id, kind) } }
        PickerButton(
            "Decimals: ${page.decimals ?: "not known"}",
            { query ->
                PickerRows(
                    (0..MOST_DECIMALS)
                        .filter { it.toString().startsWith(query) }
                        .map { number ->
                            PickerRow(number.toString(), marked = number == page.decimals) {
                                asking.ask { pages.assets.setDecimals(page.id, number) }
                            }
                        },
                )
            },
            writes = true,
        )
    }
}

@Composable
private fun PaneScope.AssetDialogs(
    pages: SetupPages,
    page: AssetPage,
    dialog: AssetDialog,
    asking: Asking,
    merging: Asking,
    onClose: () -> Unit,
) {
    val result by readCached("settings.assets.mergeOptions", pages, page.id, dialog) {
        if (dialog == AssetDialog.MERGE) pages.assets.others(page.id) else emptyList()
    }
    val options: List<Option> = (result as? PageRead.Ready)?.value ?: return
    when (dialog) {
        AssetDialog.RENAME -> {
            TextDialog("Rename", "Name", "Rename", onClose, page.name) { name -> asking.ask { pages.assets.rename(page.id, name) } }
        }

        AssetDialog.ADD -> {
            AddCodeDialog(onClose) { fact -> asking.ask { pages.assets.addFact(page.id, fact) } }
        }

        AssetDialog.DETAIL -> {
            DetailDialog(onClose) { name, value -> asking.ask { pages.assets.setDetail(page.id, name, value) } }
        }

        AssetDialog.MERGE -> {
            ChooseDialog("Merge ${page.symbol} with", "Asset", "Merge…", options, onClose) { other ->
                if (other != null) {
                    merging.ask(title = "Merge ${other.name} into ${page.symbol}") { pages.assets.merge(page.id, other.id) }
                }
            }
        }
    }
}

private enum class CodeKind(
    val label: String,
) {
    NAME("A name"),
    CURRENCY("A currency code"),
    TICKER("A ticker"),
}

@Composable
private fun AddCodeDialog(
    onClose: () -> Unit,
    onAdd: (TypedFact) -> Unit,
) {
    var kind by remember { mutableStateOf(CodeKind.TICKER) }
    var value by remember { mutableStateOf("") }
    AppDialog("Add a name or code", onDismiss = onClose) {
        Form(
            PageAction("Add", value.isNotBlank(), writes = true) {
                onClose()
                val typed = value.trim()
                onAdd(
                    when (kind) {
                        CodeKind.NAME -> TypedFact.Name(typed)
                        CodeKind.CURRENCY -> TypedFact.AssetId(AssetIdentifier.CurrencyCode(typed))
                        CodeKind.TICKER -> TypedFact.AssetId(AssetIdentifier.Ticker(typed))
                    },
                )
            },
            onClose,
        ) {
            PickerButton(
                kind.label,
                { PickerRows(CodeKind.entries.map { entry -> PickerRow(entry.label, marked = entry == kind) { kind = entry } }) },
            )
            TextInput(value, { value = it }, "What it is called")
        }
    }
}
