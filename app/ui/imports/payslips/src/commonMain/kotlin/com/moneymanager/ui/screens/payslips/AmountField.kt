package com.moneymanager.ui.screens.payslips

import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/**
 * A single-line field for an amount that selects all of it when focused, so tabbing into one and typing replaces the
 * value (a `0.00` in a new line) rather than adding to it.
 */
@Composable
internal fun AmountField(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    isError: Boolean,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
) {
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    // A click that focuses the field places its cursor just after the focus selected everything, so for a moment after
    // focusing, a cursor move that leaves the text alone selects everything again.
    var focusedAt by remember { mutableIntStateOf(0) }
    var selectAllPending by remember { mutableStateOf(false) }
    LaunchedEffect(focusedAt) {
        delay(SELECT_ALL_WINDOW)
        selectAllPending = false
    }
    // The value can change from outside (a prefill), and then the cursor goes to its end.
    val shown = if (field.text == value) field else TextFieldValue(value, TextRange(value.length))
    OutlinedTextField(
        value = shown,
        onValueChange = {
            field =
                if (selectAllPending && it.text == shown.text && it.selection.collapsed) {
                    it.copy(selection = TextRange(0, it.text.length))
                } else {
                    selectAllPending = false
                    it
                }
            if (it.text != value) onValueChange(it.text)
        },
        label = label,
        supportingText = supportingText,
        isError = isError,
        singleLine = true,
        enabled = enabled,
        modifier =
            modifier.onFocusChanged { focus ->
                if (focus.isFocused) {
                    field = shown.copy(selection = TextRange(0, shown.text.length))
                    selectAllPending = true
                    focusedAt++
                }
            },
    )
}

private val SELECT_ALL_WINDOW = 300.milliseconds
