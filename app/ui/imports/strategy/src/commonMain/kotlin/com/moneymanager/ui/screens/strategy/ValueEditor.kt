package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.ValueKind
import com.moneymanager.presenter.strategy.completions
import com.moneymanager.presenter.strategy.partValue
import com.moneymanager.presenter.strategy.patternFits
import com.moneymanager.presenter.strategy.patternProblem
import com.moneymanager.presenter.strategy.turnedRound
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words

private enum class Form(
    val title: String,
) {
    TEXT("Text"),
    FIRST("The first that isn't blank"),
    CASES("By pattern"),
    SUM("Added up"),
    PRODUCT("Multiplied"),
    MINOR("In pence or cents"),
    TIME("A time"),
}

private fun Form.titleWith(noun: String) = if (this == Form.TEXT) "$title with ${noun}s" else title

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

        // Where a time isn't asked for, it is used as text: the date that it reads as.
        Form.TIME -> Value.Time(inner, listOf("dd/MM/yyyy"), asDate = true)
    }
}

/**
 * The one control for every value. Values go inside one another, and open in place. Each says what it gives on the chosen
 * row.
 */
@Composable
internal fun ValueEditor(
    label: String,
    value: Value,
    onChange: (Value) -> Unit,
    onRemove: (() -> Unit)? = null,
    kind: ValueKind = ValueKind.TEXT,
) {
    val editing = LocalEditing.current
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        if (value is Value.Text) {
            TextInput(value.template, { onChange(Value.Text(it)) }, label)
            val offered = completions(value.template, editing.names)
            if (offered.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    offered.forEach { [name, text] -> TextAction(PageAction(name) { onChange(Value.Text(text)) }) }
                }
            }
        } else {
            Words(label, style = Theme.type.small, color = Theme.colours.quiet)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (value is Value.Text && editing.names.isNotEmpty()) {
                PickerButton(
                    "Insert a ${editing.noun}",
                    rows = { query ->
                        PickerRows(
                            editing.names
                                .filter { it.contains(query, ignoreCase = true) }
                                .map { column -> PickerRow(column) { onChange(Value.Text("${value.template}{$column}")) } },
                        )
                    },
                )
            }
            // A time that is asked for is always read with formats.
            if (kind != ValueKind.TIME) {
                PickerButton(
                    value.form.titleWith(editing.noun),
                    rows = {
                        PickerRows(
                            Form.entries.map { form ->
                                PickerRow(form.titleWith(editing.noun), marked = form == value.form) {
                                    if (form != value.form) onChange(value.turnedInto(form))
                                }
                            },
                        )
                    },
                )
            }
            if (kind == ValueKind.MOVED || kind == ValueKind.AMOUNT) {
                turnedRound(value)?.let { turned -> TextAction(PageAction("Turn the sign round") { onChange(turned) }) }
            }
            if (onRemove != null) TextAction(PageAction("Remove", run = onRemove))
        }
        if (value !is Value.Text) {
            Column(Modifier.padding(start = 12.dp), Arrangement.spacedBy(6.dp)) { Inside(value, onChange, kind) }
        }
        editing.given(value, kind)?.let { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
    }
}

@Composable
private fun Inside(
    value: Value,
    onChange: (Value) -> Unit,
    kind: ValueKind,
) {
    when (value) {
        // Its field is all of it.
        is Value.Text -> {}

        is Value.FirstOf -> {
            Several(value.values, { onChange(Value.FirstOf(it)) }, kind)
        }

        is Value.Sum -> {
            Several(value.sum, { onChange(Value.Sum(it)) }, kind)
        }

        is Value.Product -> {
            Several(value.product, { onChange(Value.Product(it)) }, ValueKind.TEXT)
        }

        is Value.Minor -> {
            ValueEditor("Amount", value.minor, { onChange(value.copy(minor = it)) })
            ValueEditor("Currency", value.of, { onChange(value.copy(of = it)) })
        }

        is Value.Cases -> {
            Cases(value, onChange)
        }

        is Value.Time -> {
            Time(value, onChange, kind)
        }
    }
}

@Composable
private fun Several(
    values: List<Value>,
    onChange: (List<Value>) -> Unit,
    kind: ValueKind,
) {
    values.forEachIndexed { index, value ->
        ValueEditor(
            "${index + 1}",
            value,
            { changed -> onChange(values.mapIndexed { at, old -> if (at == index) changed else old }) },
            onRemove = { onChange(values.filterIndexed { at, _ -> at != index }) }.takeIf { values.size > 1 },
            kind = kind,
        )
    }
    TextAction(PageAction("Add another") { onChange(values + Value.Text("")) })
}

@Composable
private fun Cases(
    value: Value.Cases,
    onChange: (Value) -> Unit,
) {
    ValueEditor("Read", value.read, { onChange(value.copy(read = it)) })
    val read = LocalEditing.current.read(value.read)
    value.cases.forEachIndexed { index, case ->
        fun replaced(changed: Case) = onChange(value.copy(cases = value.cases.mapIndexed { at, old -> if (at == index) changed else old }))
        TextInput(
            case.matches,
            { replaced(case.copy(matches = it)) },
            "If it fits",
            error = patternProblem(case.matches),
            hint = if (read != null && case.matches.isNotEmpty() && patternFits(case.matches, read)) "Fits the chosen row" else "",
        )
        ValueEditor(
            "It gives",
            case.gives,
            { replaced(case.copy(gives = it)) },
            onRemove = { onChange(value.copy(cases = value.cases.filterIndexed { at, _ -> at != index })) }.takeIf { value.cases.size > 1 },
        )
        if (read != null) {
            MakePattern(read) { span ->
                val made = partValue(value.read, read, span).cases.single()
                replaced(made)
            }
        }
    }
    TextAction(PageAction("Add a case") { onChange(value.copy(cases = value.cases + Case("", Value.Text("")))) })
}

/** "Make a pattern from this row": opens the row's text, where the part to take is selected. */
@Composable
internal fun MakePattern(
    text: String,
    onMake: (IntRange) -> Unit,
) {
    var open by remember(text) { mutableStateOf(false) }
    if (!open) {
        TextAction(PageAction("Make a pattern from this row") { open = true })
        return
    }
    SelectPart(text) { span ->
        TextAction(
            PageAction("Use the selection", enabled = span != null) {
                span?.let(onMake)
                open = false
            },
        )
    }
}

@Composable
private fun Time(
    value: Value.Time,
    onChange: (Value) -> Unit,
    kind: ValueKind,
) {
    ValueEditor("Read", value.read, { onChange(value.copy(read = it)) })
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
    Formats(value, onChange)
    value.zone?.let { zone ->
        ValueEditor("Zone", zone, { onChange(value.copy(zone = it)) }, onRemove = { onChange(value.copy(zone = null)) })
    }
    value.yearFrom?.let { from ->
        ValueEditor(
            "Take the year from",
            from,
            { onChange(value.copy(yearFrom = it)) },
            onRemove = { onChange(value.copy(yearFrom = null)) },
            kind = ValueKind.TIME,
        )
    }
    value.yearStart?.let { start ->
        TextInput(start, { onChange(value.copy(yearStart = it)) }, "Each year begins (MM-dd)")
        TextAction(PageAction("Remove the start of the year") { onChange(value.copy(yearStart = null)) })
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (value.zone == null) TextAction(PageAction("Add a zone") { onChange(value.copy(zone = Value.Text("Europe/London"))) })
        if (value.yearFrom == null) {
            TextAction(
                PageAction("The year isn't printed") {
                    onChange(value.copy(yearFrom = Value.Time(Value.Text(""), listOf("dd/MM/yyyy"))))
                },
            )
        }
        if (value.yearStart == null) TextAction(PageAction("The year begins on another day") { onChange(value.copy(yearStart = "04-06")) })
    }
    if (kind != ValueKind.TIME) TickBox("Used as text, as the date", value.asDate, { onChange(value.copy(asDate = it)) })
}

/** The formats that fit every value of the column, and what the chosen ones don't read. */
@Composable
private fun Formats(
    value: Value.Time,
    onChange: (Value) -> Unit,
) {
    val advice = LocalEditing.current.advice(value) ?: return
    if (advice.rows == 0) return
    if (advice.read < advice.rows) {
        Words("These read ${advice.read} of ${advice.rows}", style = Theme.type.small, color = Theme.colours.wrong)
    }
    if (advice.eitherWay) {
        Words("Day first and month first both fit: choose one.", style = Theme.type.small, color = Theme.colours.doubt)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        advice.fitting.filter { listOf(it) != value.formats }.forEach { format ->
            TextAction(PageAction("$format, fits all ${advice.rows}") { onChange(value.copy(formats = listOf(format))) })
        }
    }
}

private fun String.formats(): List<String> = split(",").map { it.trim() }.filter { it.isNotEmpty() }
