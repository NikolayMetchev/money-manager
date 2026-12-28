package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.Option
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.Picker
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextInput

/** Asks for one line of text. [taken] says why what is typed can't be used, as it is typed. */
@Composable
internal fun TextDialog(
    title: String,
    label: String,
    save: String,
    onClose: () -> Unit,
    initial: String = "",
    taken: (String) -> String? = { null },
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val problem = taken(text)
    val usable = text.isNotBlank() && text.trim() != initial && problem == null
    AppDialog(title, onDismiss = onClose) {
        Form(
            PageAction(save, usable, writes = true) {
                onClose()
                onSave(text.trim())
            },
            onClose,
        ) {
            TextInput(text, { text = it }, label, error = problem)
        }
    }
}

/** Asks for one of [options]. [none] offers to choose none of them, as `null`. */
@Composable
internal fun ChooseDialog(
    title: String,
    label: String,
    save: String,
    options: List<Option>,
    onClose: () -> Unit,
    none: String? = null,
    onSave: (Option?) -> Unit,
) {
    var chosen by remember { mutableStateOf<Option?>(null) }
    var picked by remember { mutableStateOf(false) }
    AppDialog(title, onDismiss = onClose) {
        Form(
            PageAction(save, picked, writes = true) {
                onClose()
                onSave(chosen)
            },
            onClose,
        ) {
            OptionPicker(label, options, if (picked) chosen?.name ?: none.orEmpty() else "", none) {
                chosen = it
                picked = true
            }
        }
    }
}

@Composable
internal fun OptionPicker(
    label: String,
    options: List<Option>,
    shown: String,
    none: String? = null,
    writes: Boolean = false,
    onChosen: (Option?) -> Unit,
) {
    Picker(
        label,
        shown,
        { query ->
            PickerRows(
                options
                    .filter { it.name.contains(query, ignoreCase = true) || it.about.contains(query, ignoreCase = true) }
                    .map { option -> PickerRow(option.name, option.about) { onChosen(option) } },
                listOfNotNull(none?.let { PickerRow(it) { onChosen(null) } }),
            )
        },
        writes = writes,
    )
}
