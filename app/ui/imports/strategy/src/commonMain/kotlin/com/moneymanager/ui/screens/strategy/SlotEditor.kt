package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.Block
import com.moneymanager.presenter.strategy.Slot
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words

/**
 * Parts of a "Then" that belong together. [rename] is given where there is more than one line of a kind, so that its name
 * tells them apart.
 */
@Composable
internal fun BlockEditor(
    block: Block,
    then: Then,
    rename: ((String) -> Unit)?,
    onChange: (Then) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        block.title?.let { Words(it, style = Theme.type.name) }
        val line = block.line
        if (line != null && rename != null) LineName(line, rename)
        block.slots.forEach { SlotEditor(it, onChange) }
        val title = block.title ?: return@Column
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (block.more.isNotEmpty()) {
                PickerButton(
                    "Add to ${title.replaceFirstChar { it.lowercase() }}",
                    rows = { query ->
                        PickerRows(
                            block.more
                                .filter { it.label.contains(query, ignoreCase = true) }
                                .map { addition -> PickerRow(addition.label) { onChange(addition.add(then)) } },
                        )
                    },
                )
            }
            block.removed?.let { without ->
                TextAction(PageAction("Remove ${title.replaceFirstChar { it.lowercase() }}") { onChange(without) })
            }
        }
    }
}

/** A line's name is changed when it is said, not letter by letter: a name half typed would be another line's. */
@Composable
internal fun LineName(
    name: String,
    rename: (String) -> Unit,
    label: String = "Line's name",
) {
    var typed by remember(name) { mutableStateOf(name) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextInput(typed, { typed = it }, label, Modifier.weight(1f), onSubmit = { rename(typed) })
        TextAction(PageAction("Rename", enabled = typed.isNotBlank() && typed != name) { rename(typed) })
    }
}

/** One thing that a rule's "Then" says. */
@Composable
internal fun SlotEditor(
    slot: Slot,
    onChange: (Then) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(2.dp)) {
        when (slot) {
            is Slot.Values -> {
                ValueEditor(
                    slot.label,
                    slot.value,
                    { onChange(slot.change(it)) },
                    onRemove = { onChange(slot.change(null)) },
                    kind = slot.kind,
                )
            }

            is Slot.Named -> {
                Words(slot.label, style = Theme.type.small, color = Theme.colours.quiet)
                TextInput(slot.name, { onChange(slot.change(it, slot.value)) }, "${slot.label}: name")
                ValueEditor(
                    slot.name.ifEmpty { slot.label },
                    slot.value,
                    { onChange(slot.change(slot.name, it)) },
                    onRemove = { onChange(slot.change(slot.name, null)) },
                )
            }

            is Slot.Plain -> {
                TextInput(slot.text, { onChange(slot.change(it)) }, slot.label)
                TextAction(PageAction("Remove") { onChange(slot.change(null)) })
            }

            is Slot.Flag -> {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    TickBox(slot.label, slot.ticked, { onChange(slot.change(it)) })
                    TextAction(PageAction("Remove") { onChange(slot.change(null)) })
                }
            }

            is Slot.Choice -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Words(slot.label, style = Theme.type.small, color = Theme.colours.quiet)
                    PickerButton(
                        slot.chosen ?: "not said",
                        rows = {
                            PickerRows(
                                slot.options.map { option ->
                                    PickerRow(option, marked = option == slot.chosen) { onChange(slot.change(option)) }
                                },
                                pinned = listOf(PickerRow("Take it away") { onChange(slot.change(null)) }),
                            )
                        },
                    )
                }
            }
        }
    }
}
