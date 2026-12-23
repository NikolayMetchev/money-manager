package com.moneymanager.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.strategy.Then
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.strategy.Slot
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** One thing that a rule's "Then" says. */
@Composable
internal fun SlotEditor(
    slot: Slot,
    columns: List<String>,
    onChange: (Then) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(2.dp)) {
        when (slot) {
            is Slot.Values -> {
                ValueEditor(slot.label, slot.value, columns, { onChange(slot.change(it)) }, onRemove = { onChange(slot.change(null)) })
            }

            is Slot.Named -> {
                Words(slot.label, style = Theme.type.small, color = Theme.colours.quiet)
                TextInput(slot.name, { onChange(slot.change(it, slot.value)) }, "${slot.label}: name")
                ValueEditor(
                    slot.name.ifEmpty { slot.label },
                    slot.value,
                    columns,
                    { onChange(slot.change(slot.name, it)) },
                    onRemove = { onChange(slot.change(slot.name, null)) },
                )
            }

            is Slot.Plain -> {
                TextInput(slot.text, { onChange(slot.change(it)) }, slot.label)
                TextAction(PageAction("Remove") { onChange(slot.change(null)) })
            }

            is Slot.Choice -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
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
