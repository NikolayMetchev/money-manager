package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.tabLeaves

/**
 * A text in which a part is selected, to make something of it. [actions] is given the selected part's place, or null
 * while nothing is selected.
 */
@Composable
internal fun SelectPart(
    text: String,
    modifier: Modifier = Modifier,
    actions: @Composable (IntRange?) -> Unit,
) {
    // A new text starts with nothing selected.
    val state = key(text) { rememberTextFieldState(text) }
    // Pressing what to make of the part takes the selection away from the text, so the last one is kept.
    var part by remember(text) { mutableStateOf<IntRange?>(null) }
    LaunchedEffect(state) {
        snapshotFlow { state.selection }.collect { if (!it.collapsed) part = it.min..<it.max }
    }
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Words("Select the part", style = Theme.type.small, color = Theme.colours.quiet)
        BasicTextField(
            state,
            Modifier
                .fillMaxWidth()
                .tabLeaves()
                .border(1.dp, Theme.colours.rule)
                .padding(6.dp)
                .semantics { contentDescription = "Select the part" },
            readOnly = true,
            textStyle = Theme.type.name.copy(color = Theme.colours.ink),
        )
        part?.let { Words("Selected: \"${text.substring(it)}\"", style = Theme.type.small) }
        actions(part)
    }
}
