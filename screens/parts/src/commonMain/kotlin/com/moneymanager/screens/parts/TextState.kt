package com.moneymanager.screens.parts

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange

/**
 * The state that a text field edits, for a caller that holds its text as a value. The cursor goes to the end of text
 * that the caller put there, such as a key loaded from a file, or takes all of it with [selectAll].
 *
 * It isn't saved with the screen's state, as some of these are passwords.
 */
@Composable
internal fun textState(
    value: String,
    onValueChange: (String) -> Unit,
    selectAll: Boolean = false,
): TextFieldState {
    val state = remember { TextFieldState(value) }
    val changed by rememberUpdatedState(onValueChange)
    val held by rememberUpdatedState(value)
    LaunchedEffect(value, selectAll) {
        if (state.text.toString() != value || selectAll) {
            state.edit {
                replace(0, length, value)
                selection = if (selectAll) TextRange(0, length) else TextRange(length)
            }
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { typed -> if (typed != held) changed(typed) }
    }
    return state
}
