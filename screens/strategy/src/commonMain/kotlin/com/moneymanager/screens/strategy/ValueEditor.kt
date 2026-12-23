package com.moneymanager.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.moneymanager.core.strategy.Case
import com.moneymanager.core.strategy.Value
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

private enum class Form(
    val title: String,
) {
    TEXT("Text with columns"),
    FIRST("The first that isn't blank"),
    CASES("By pattern"),
    SUM("Added up"),
    PRODUCT("Multiplied"),
    MINOR("In pence or cents"),
    TIME("A time"),
}

private val Value.form: Form
    get() =
        when (this) {
            is Value.Text -> Form.TEXT
            is Value.FirstOf -> Form.FIRST
            is Value.Cases -> Form.CASES
            is Value.Sum -> Form.SUM
            is Value.Product -> Form.PRODUCT
            is Value.Minor -> Form.MINOR
            is Value.Time -> Form.TIME
        }

/** The value that another is made from, when its form is changed. */
private fun Value.first(): Value =
    when (this) {
        is Value.Text -> this
        is Value.FirstOf -> values.firstOrNull() ?: Value.Text("")
        is Value.Cases -> read
        is Value.Sum -> sum.firstOrNull() ?: Value.Text("")
        is Value.Product -> product.firstOrNull() ?: Value.Text("")
        is Value.Minor -> minor
        is Value.Time -> read
    }

private fun Value.turnedInto(form: Form): Value {
    val inner = first()
    return when (form) {
        Form.TEXT -> inner
        Form.FIRST -> Value.FirstOf(listOf(inner, Value.Text("")))
        Form.CASES -> Value.Cases(inner, listOf(Case("", Value.Text(""))))
        Form.SUM -> Value.Sum(listOf(inner, Value.Text("")))
        Form.PRODUCT -> Value.Product(listOf(inner, Value.Text("")))
        Form.MINOR -> Value.Minor(inner, Value.Text(""))
        Form.TIME -> Value.Time(inner, listOf("dd/MM/yyyy"))
    }
}

/** The one control for every value. Values go inside one another, and open in place. */
@Composable
internal fun ValueEditor(
    label: String,
    value: Value,
    columns: List<String>,
    onChange: (Value) -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        if (value is Value.Text) {
            TextInput(value.template, { onChange(Value.Text(it)) }, label)
        } else {
            Words(label, style = Theme.type.small, color = Theme.colours.quiet)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (value is Value.Text && columns.isNotEmpty()) {
                PickerButton(
                    "Insert a column",
                    rows = { query ->
                        PickerRows(
                            columns
                                .filter { it.contains(query, ignoreCase = true) }
                                .map { column -> PickerRow(column) { onChange(Value.Text("${value.template}{$column}")) } },
                        )
                    },
                )
            }
            PickerButton(
                value.form.title,
                rows = {
                    PickerRows(
                        Form.entries.map { form ->
                            PickerRow(form.title, marked = form == value.form) {
                                if (form != value.form) onChange(value.turnedInto(form))
                            }
                        },
                    )
                },
            )
            if (onRemove != null) TextAction(PageAction("Remove", run = onRemove))
        }
        if (value !is Value.Text) {
            Column(Modifier.padding(start = 12.dp), Arrangement.spacedBy(6.dp)) { Inside(value, columns, onChange) }
        }
    }
}

@Composable
private fun Inside(
    value: Value,
    columns: List<String>,
    onChange: (Value) -> Unit,
) {
    when (value) {
        // Its field is all of it.
        is Value.Text -> {}

        is Value.FirstOf -> {
            Several(value.values, columns) { onChange(Value.FirstOf(it)) }
        }

        is Value.Sum -> {
            Several(value.sum, columns) { onChange(Value.Sum(it)) }
        }

        is Value.Product -> {
            Several(value.product, columns) { onChange(Value.Product(it)) }
        }

        is Value.Minor -> {
            ValueEditor("Amount", value.minor, columns, { onChange(value.copy(minor = it)) })
            ValueEditor("Currency", value.of, columns, { onChange(value.copy(of = it)) })
        }

        is Value.Cases -> {
            Cases(value, columns, onChange)
        }

        is Value.Time -> {
            Time(value, columns, onChange)
        }
    }
}

@Composable
private fun Several(
    values: List<Value>,
    columns: List<String>,
    onChange: (List<Value>) -> Unit,
) {
    values.forEachIndexed { index, value ->
        ValueEditor(
            "${index + 1}",
            value,
            columns,
            { changed -> onChange(values.mapIndexed { at, old -> if (at == index) changed else old }) },
            onRemove = { onChange(values.filterIndexed { at, _ -> at != index }) }.takeIf { values.size > 1 },
        )
    }
    TextAction(PageAction("Add another") { onChange(values + Value.Text("")) })
}

@Composable
private fun Cases(
    value: Value.Cases,
    columns: List<String>,
    onChange: (Value) -> Unit,
) {
    ValueEditor("Read", value.read, columns, { onChange(value.copy(read = it)) })
    value.cases.forEachIndexed { index, case ->
        fun replaced(changed: Case) = onChange(value.copy(cases = value.cases.mapIndexed { at, old -> if (at == index) changed else old }))
        TextInput(case.matches, { replaced(case.copy(matches = it)) }, "If it fits")
        ValueEditor(
            "It gives",
            case.gives,
            columns,
            { replaced(case.copy(gives = it)) },
            onRemove = { onChange(value.copy(cases = value.cases.filterIndexed { at, _ -> at != index })) }.takeIf { value.cases.size > 1 },
        )
    }
    TextAction(PageAction("Add a case") { onChange(value.copy(cases = value.cases + Case("", Value.Text("")))) })
}

@Composable
private fun Time(
    value: Value.Time,
    columns: List<String>,
    onChange: (Value) -> Unit,
) {
    ValueEditor("Read", value.read, columns, { onChange(value.copy(read = it)) })
    // Kept as typed, so that a comma can be typed before what follows it.
    var formats by remember { mutableStateOf(value.formats.joinToString(", ")) }
    if (formats.formats() != value.formats) formats = value.formats.joinToString(", ")
    TextInput(
        formats,
        {
            formats = it
            onChange(value.copy(formats = it.formats()))
        },
        "Formats, in order",
        hint = "Such as dd/MM/yyyy HH:mm, iso, seconds or milliseconds",
    )
    value.zone?.let { zone ->
        ValueEditor("Zone", zone, columns, { onChange(value.copy(zone = it)) }, onRemove = { onChange(value.copy(zone = null)) })
    } ?: TextAction(PageAction("Add a zone") { onChange(value.copy(zone = Value.Text("Europe/London"))) })
}

private fun String.formats(): List<String> = split(",").map { it.trim() }.filter { it.isNotEmpty() }
