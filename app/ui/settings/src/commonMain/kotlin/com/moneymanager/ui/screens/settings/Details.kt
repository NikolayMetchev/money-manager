package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.DetailLine
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput

/** What a person typed about a thing, such as an address. */
internal fun LazyListScope.details(
    details: List<DetailLine>,
    onAdd: () -> Unit,
    onRemove: (DetailLine) -> Unit,
) {
    item("details") {
        if (details.isEmpty()) {
            TextAction(PageAction("Add a detail", run = onAdd, writes = true))
        } else {
            Section("Details", Modifier.padding(top = 12.dp)) {
                details.forEach { detail ->
                    ListRow(detail.name, about = detail.value)
                    TextAction(PageAction("Remove ${detail.name}", writes = true) { onRemove(detail) })
                }
                TextAction(PageAction("Add a detail", run = onAdd, writes = true))
            }
        }
    }
}

@Composable
internal fun DetailDialog(
    onClose: () -> Unit,
    onSave: (name: String, value: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    AppDialog("Add a detail", onDismiss = onClose) {
        Form(
            PageAction("Add", name.isNotBlank() && value.isNotBlank()) {
                onClose()
                onSave(name, value)
            },
            onClose,
        ) {
            TextInput(name, { name = it }, "What it is, such as Branch")
            TextInput(value, { value = it }, "Value")
        }
    }
}
