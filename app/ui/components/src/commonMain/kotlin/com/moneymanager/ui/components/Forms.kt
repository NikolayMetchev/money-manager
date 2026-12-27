package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.dateProblem
import com.moneymanager.presenter.parts.timeProblem
import com.moneymanager.presenter.parts.typedAmount
import kotlinx.datetime.LocalDate

/** What Enter does in a field of the form around it, when the form can be saved. */
internal val LocalSubmit = staticCompositionLocalOf<(() -> Unit)?> { null }

private val KeyEvent.isEnterDown: Boolean
    get() = type == KeyEventType.KeyDown && (key == Key.Enter || key == Key.NumPadEnter)

/**
 * A form: its fields, then Cancel and Save. It is saved as a whole, by the button or by Enter, and left by Cancel or
 * Escape. A field that has a use of its own for a key, such as an open [Picker], keeps it.
 *
 * [save] can't be chosen until what the page checks is right; the form's [content] says what isn't.
 */
@Composable
fun Form(
    save: PageAction,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val submit = save.run.takeIf { save.choosable }
    CompositionLocalProvider(LocalSubmit provides submit) {
        Column(
            modifier.onKeyEvent { event ->
                when {
                    event.isEnterDown && submit != null -> {
                        submit()
                        true
                    }

                    event.type == KeyEventType.KeyDown && event.key == Key.Escape -> {
                        onCancel()
                        true
                    }

                    else -> {
                        false
                    }
                }
            },
            Arrangement.spacedBy(12.dp),
        ) {
            content()
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextAction(PageAction("Cancel", run = onCancel))
                Column(Modifier.weight(1f)) {}
                PrimaryButton(save)
            }
        }
    }
}

/** A field of a form: its name over it, and under it what is wrong, or a [hint] such as what a source says. */
@Composable
fun Field(
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String = "",
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        Words(label, style = Theme.type.small, color = Theme.colours.quiet)
        content()
        if (error != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Symbol(Icon.WARNING, Theme.colours.wrong, Modifier.padding(top = 2.dp), 14.dp)
                Words(error, style = Theme.type.small, color = Theme.colours.wrong)
            }
        }
        if (hint.isNotEmpty()) Words(hint, style = Theme.type.small, color = Theme.colours.quiet)
    }
}

/** The line that is written on. */
@Composable
internal fun InputLine(
    wrong: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.touchable(32.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        Rule(color = if (wrong) Theme.colours.wrong else Theme.colours.quiet)
    }
}

/**
 * A field that text is typed into. Every other field with typing is one of these.
 *
 * @param suffix said after the text, such as the asset of an amount.
 * @param secret hides what is typed.
 * @param onSubmit what Enter does, if it isn't saving the form around the field.
 * @param onFocus hears whether the field has the focus.
 */
@Composable
fun TextInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String = "",
    placeholder: String = "",
    suffix: String = "",
    enabled: Boolean = true,
    secret: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
    onFocus: (Boolean) -> Unit = {},
) {
    val state = textState(value, onValueChange)
    val submit = onSubmit ?: LocalSubmit.current
    val field =
        Modifier
            .fillMaxWidth()
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .onFocusChanged { onFocus(it.isFocused) }
            .onPreviewKeyEvent { event ->
                (event.isEnterDown && submit != null).also { if (it) submit?.invoke() }
            }.semantics {
                contentDescription = label
                if (error != null) error(error)
            }
    val style = Theme.type.name.copy(color = if (enabled) Theme.colours.ink else Theme.colours.quiet)
    val cursor = SolidColor(Theme.colours.accent)
    val options =
        KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else keyboard,
            imeAction = if (submit != null) ImeAction.Done else ImeAction.Default,
        )
    val action = KeyboardActionHandler { submit?.invoke() }
    val decorator =
        TextFieldDecorator { inner ->
            Box {
                if (state.text.isEmpty() && placeholder.isNotEmpty()) {
                    Words(placeholder, style = Theme.type.name, color = Theme.colours.quiet)
                }
                inner()
            }
        }
    Field(label, modifier, error = error, hint = hint) {
        InputLine(wrong = error != null) {
            Box(Modifier.weight(1f)) {
                if (secret) {
                    BasicSecureTextField(
                        state,
                        field,
                        enabled = enabled,
                        textStyle = style,
                        keyboardOptions = options,
                        onKeyboardAction = action,
                        cursorBrush = cursor,
                        decorator = decorator,
                    )
                } else {
                    BasicTextField(
                        state,
                        field,
                        enabled = enabled,
                        textStyle = style,
                        keyboardOptions = options,
                        onKeyboardAction = action,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        cursorBrush = cursor,
                        decorator = decorator,
                    )
                }
            }
            if (suffix.isNotEmpty()) Words(suffix, style = Theme.type.asset, color = Theme.colours.quiet)
        }
    }
}

/** A field whose text means something. What is wrong with it is said once it has been left, not while it is typed. */
@Composable
private fun CheckedInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    problem: String?,
    modifier: Modifier,
    hint: String,
    suffix: String = "",
    enabled: Boolean = true,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    var focused by remember { mutableStateOf(false) }
    TextInput(
        value,
        onValueChange,
        label,
        modifier,
        error = problem.takeUnless { focused },
        hint = hint,
        suffix = suffix,
        enabled = enabled,
        keyboard = keyboard,
        onFocus = { focused = it },
    )
}

/**
 * An amount of [asset]. Its text is read with [typedAmount], which the page uses too. [problem] is for what the page
 * checks beyond that, such as that the parts add up.
 */
@Composable
fun AmountInput(
    value: String,
    onValueChange: (String) -> Unit,
    asset: String,
    modifier: Modifier = Modifier,
    label: String = "Amount",
    signed: Boolean = false,
    problem: String? = null,
    hint: String = "",
    enabled: Boolean = true,
) {
    val wrong = (typedAmount(value, signed) as? TypedAmount.Wrong)?.reason
    CheckedInput(value, onValueChange, label, wrong ?: problem, modifier, hint, asset, enabled, KeyboardType.Decimal)
}

/** A typed date, between [earliest] and [latest] where they are given. [onClear] adds "Clear". */
@Composable
fun DateInput(
    value: String,
    onValueChange: (String) -> Unit,
    today: LocalDate,
    modifier: Modifier = Modifier,
    label: String = "Date",
    earliest: LocalDate? = null,
    latest: LocalDate? = null,
    hint: String = "",
    enabled: Boolean = true,
    onClear: (() -> Unit)? = null,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        CheckedInput(
            value,
            onValueChange,
            label,
            dateProblem(value, today, earliest, latest),
            Modifier.weight(1f),
            hint,
            enabled = enabled,
        )
        if (onClear != null) TextAction(PageAction("Clear", enabled = enabled && value.isNotEmpty(), run = onClear))
    }
}

/** A typed time of day. */
@Composable
fun TimeInput(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Time",
    enabled: Boolean = true,
) {
    CheckedInput(value, onValueChange, label, timeProblem(value), modifier, "", enabled = enabled)
}

/** A password, an API key or any other secret. */
@Composable
fun PasswordInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String = "",
    placeholder: String = "",
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
) {
    TextInput(
        value,
        onValueChange,
        label,
        modifier,
        error = error,
        hint = hint,
        placeholder = placeholder,
        secret = true,
        focusRequester = focusRequester,
        onSubmit = onSubmit,
    )
}

/** Something that is so or isn't. */
@Composable
fun TickBox(
    label: String,
    ticked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    writes: Boolean = false,
) {
    val choosable = enabled && offered(writes)
    Row(
        modifier
            .alpha(if (choosable) 1f else DISABLED_ALPHA)
            .toggleable(ticked, enabled = choosable, role = Role.Checkbox, onValueChange = onChange)
            .touchable(30.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(
            if (ticked) Icon.TICKED_BOX else Icon.BOX,
            if (ticked) Theme.colours.accent else Theme.colours.quiet,
            size = 18.dp,
        )
        Words(label)
    }
}

/** A text of many lines that is written by hand, such as a query or a file's source. */
@Composable
fun TextArea(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String = "",
    enabled: Boolean = true,
) {
    val state = textState(value, onValueChange)
    Field(label, modifier, error = error, hint = hint) {
        BasicTextField(
            state,
            Modifier.fillMaxWidth().tabLeaves().semantics {
                contentDescription = label
                if (error != null) error(error)
            },
            enabled = enabled,
            textStyle = Theme.type.body.copy(color = Theme.colours.ink),
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3),
            cursorBrush = SolidColor(Theme.colours.accent),
        )
        Rule(color = if (error != null) Theme.colours.wrong else Theme.colours.quiet)
    }
}
