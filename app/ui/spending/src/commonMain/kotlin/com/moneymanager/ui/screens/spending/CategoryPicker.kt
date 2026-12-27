package com.moneymanager.ui.screens.spending

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.setup.CategoryNode
import com.moneymanager.importengineapi.CategoryChoice
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words

/**
 * Chooses a category. One that isn't there yet is typed, and the picker then offers to make it, and asks what it is part
 * of.
 */
@Composable
internal fun CategoryPicker(
    label: String,
    categories: List<CategoryNode>,
    onChoose: (CategoryChoice) -> Unit,
    modifier: Modifier = Modifier,
) {
    var typed by remember { mutableStateOf<String?>(null) }
    var parent by remember { mutableStateOf<CategoryNode?>(null) }
    val names = categories.associate { it.id to it.name }
    val name = typed
    if (name == null) {
        PickerButton(label, { query ->
            val wanted = query.trim()
            val exists = categories.any { it.name.equals(wanted, ignoreCase = true) }
            PickerRows(
                categories
                    .filter { it.name.contains(wanted, ignoreCase = true) }
                    .map { node ->
                        PickerRow(node.name, detail = node.parent?.let { "in ${names[it].orEmpty()}" }.orEmpty()) {
                            onChoose(CategoryChoice.Existing(node.id))
                        }
                    },
                if (wanted.isEmpty() || exists) emptyList() else listOf(PickerRow("+ Make \"$wanted\"") { typed = wanted }),
            )
        }, modifier, writes = true)
        return
    }
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Words("New category \"$name\", part of", style = Theme.type.small)
        PickerButton(parent?.name ?: "At the top", { query ->
            PickerRows(
                categories
                    .filter { it.name.contains(query.trim(), ignoreCase = true) }
                    .map { node -> PickerRow(node.name) { parent = node } },
                listOf(PickerRow("At the top") { parent = null }),
            )
        })
        TextAction(
            PageAction("Give it", writes = true) {
                onChoose(CategoryChoice.Named(name, parent?.id))
                typed = null
            },
        )
        TextAction(PageAction("Cancel") { typed = null })
    }
}
