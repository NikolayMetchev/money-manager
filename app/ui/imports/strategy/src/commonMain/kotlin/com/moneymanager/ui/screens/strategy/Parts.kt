package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.Problem
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.added
import com.moneymanager.presenter.strategy.renamedAt
import com.moneymanager.presenter.strategy.without
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words

/** What is wrong at [path] or within it, said under the field that it is about. */
internal fun List<Problem>.at(path: String): String? =
    filter { it.path == path || it.path.startsWith("$path.") || it.path.startsWith("$path[") }
        .joinToString("\n") { it.message }
        .ifEmpty { null }

@Composable
internal fun Heading(text: String) = Words(text, style = Theme.type.heading)

@Composable
internal fun Quiet(text: String) = Words(text, style = Theme.type.small, color = Theme.colours.quiet)

/** A text of one line that is optional: blank says nothing. */
@Composable
internal fun OptionalText(
    text: String?,
    label: String,
    onChange: (String?) -> Unit,
    placeholder: String = "",
    error: String? = null,
    hint: String = "",
) {
    TextInput(text.orEmpty(), { onChange(it.ifBlank { null }) }, label, placeholder = placeholder, error = error, hint = hint)
}

/** A whole number, or nothing. */
@Composable
internal fun NumberInput(
    number: Long?,
    label: String,
    onChange: (Long?) -> Unit,
    placeholder: String = "",
    error: String? = null,
) {
    TextInput(
        number?.toString().orEmpty(),
        { typed -> if (typed.length <= MAX_DIGITS && typed.all { it.isDigit() }) onChange(typed.toLongOrNull()) },
        label,
        placeholder = placeholder,
        error = error,
    )
}

private const val MAX_DIGITS = 15

/** One of a few, chosen from a list. */
@Composable
internal fun <T> OneOf(
    label: String,
    options: List<T>,
    chosen: T,
    title: (T) -> String,
    onChoose: (T) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Quiet(label)
        PickerButton(
            title(chosen),
            rows = {
                PickerRows(options.map { option -> PickerRow(title(option), marked = option == chosen) { onChoose(option) } })
            },
        )
    }
}

/** Names and what each holds, such as headers: each can be changed or removed, and one added. */
@Composable
internal fun TextPairs(
    title: String,
    pairs: Map<String, String>,
    add: String,
    onChange: (Map<String, String>) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Quiet(title)
        pairs.entries.forEachIndexed { index, [name, value] ->
            Column(Modifier.padding(start = 12.dp)) {
                TextInput(name, { onChange(pairs.renamedAt(index, it)) }, "Name")
                TextInput(value, { onChange(pairs + (name to it)) }, "Value")
                TextAction(PageAction("Remove $name") { onChange(pairs.without(index)) })
            }
        }
        TextAction(PageAction(add) { onChange(pairs.added("")) })
    }
}

/** Names and the values that fill them, such as query parameters. */
@Composable
internal fun ValuePairs(
    title: String,
    pairs: Map<String, Value>,
    add: String,
    onChange: (Map<String, Value>) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Quiet(title)
        pairs.entries.forEachIndexed { index, [name, value] ->
            Column(Modifier.padding(start = 12.dp)) {
                TextInput(name, { onChange(pairs.renamedAt(index, it)) }, "Name")
                ValueEditor(
                    name.ifEmpty { title },
                    value,
                    { onChange(pairs + (name to it)) },
                    onRemove = { onChange(pairs.without(index)) },
                )
            }
        }
        TextAction(PageAction(add) { onChange(pairs.added(Value.Text(""))) })
    }
}
