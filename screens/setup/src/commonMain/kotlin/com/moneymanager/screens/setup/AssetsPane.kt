package com.moneymanager.screens.setup

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.model.AssetKind
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.setup.AssetPageRef
import com.moneymanager.pages.setup.SetupPage
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.pages.setup.SetupRef
import com.moneymanager.pages.setup.label
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AppDialog
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.FilterBar
import com.moneymanager.screens.parts.Form
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.rememberAsking
import kotlinx.coroutines.launch

@Composable
internal fun PaneScope.AssetsPane(pages: SetupPages) {
    val result by read(pages) { pages.assets.list() }
    var find by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val asking = rememberAsking("assets")
    val scope = rememberCoroutineScope()
    ReadContent(result) { groups ->
        PageColumn {
            val add = PageAction("Add", writes = true) { adding = true }
            val catalogue = PageAction("From catalogue") { open(SetupRef(SetupPage.CATALOGUE)) }
            PageHeading("Assets", actions = listOfNotNull(add, catalogue.takeIf { pages.catalogue != null }), back = back)
            FilterBar(find, { find = it }, "Find an asset, by any name or code", Modifier.padding(vertical = 4.dp))
            val found = groups.map { it.copy(rows = it.rows.filter { row -> row.matches(find) }) }.filter { it.rows.isNotEmpty() }
            if (found.isEmpty()) Empty(if (groups.isEmpty()) "Add a file, and what it names is here" else "No asset is called that")
            found.forEach { group ->
                Section(group.title) {
                    group.rows.forEach { row ->
                        ListRow(
                            "${row.symbol}  ${row.name}",
                            amounts = listOf(row.held),
                            chosen = chosen == AssetPageRef(row.id),
                            onClick = { open(AssetPageRef(row.id)) },
                        )
                    }
                }
            }
        }
    }
    if (adding) {
        AddAssetDialog({ adding = false }) { code, name, kind ->
            asking.ask(onSaved = { scope.launch { pages.assets.named(code)?.let { open(AssetPageRef(it)) } } }) {
                pages.assets.add(code, name, kind)
            }
        }
    }
}

@Composable
private fun AddAssetDialog(
    onClose: () -> Unit,
    onAdd: (code: String, name: String, kind: AssetKind) -> Unit,
) {
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(AssetKind.CURRENCY) }
    AppDialog("Add an asset", onDismiss = onClose) {
        Form(
            PageAction("Add", code.isNotBlank(), writes = true) {
                onClose()
                onAdd(code, name, kind)
            },
            onClose,
        ) {
            KindButton(kind) { kind = it }
            TextInput(code, { code = it }, "Code, such as CHF or BTC")
            TextInput(name, { name = it }, "Name")
        }
    }
}

@Composable
internal fun KindButton(
    kind: AssetKind?,
    writes: Boolean = false,
    onKind: (AssetKind) -> Unit,
) {
    PickerButton(
        "Kind: ${kind?.label ?: "not known"}",
        { PickerRows(AssetKind.entries.map { entry -> PickerRow(entry.label, marked = entry == kind) { onKind(entry) } }) },
        writes = writes,
    )
}
