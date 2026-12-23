package com.moneymanager.screens.parts

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A filter that is in force. Taking it away is one click on it. */
data class AppliedFilter(
    val label: String,
    val remove: () -> Unit,
)

/**
 * What narrows a list: a box to search in, unless [search] is null, the filters in force, and under [choices] the ones that can be added, each
 * usually a [PickerButton].
 */
@Composable
fun FilterBar(
    search: String?,
    onSearch: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    applied: List<AppliedFilter> = emptyList(),
    choices: (@Composable FlowRowScope.() -> Unit)? = null,
) {
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        if (search != null) SearchLine(search, onSearch, hint)
        if (applied.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                applied.forEach { FilterChip(it) }
            }
        }
        if (choices != null) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), content = choices)
        }
    }
}

@Composable
private fun SearchLine(
    search: String,
    onSearch: (String) -> Unit,
    hint: String,
) {
    InputLine(wrong = false) {
        Symbol(Icon.SEARCH, Theme.colours.quiet, size = 16.dp)
        val state = textState(search, onSearch)
        BasicTextField(
            state,
            Modifier.weight(1f).semantics { contentDescription = hint },
            textStyle = Theme.type.name.copy(color = Theme.colours.ink),
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(Theme.colours.accent),
            decorator = { field ->
                Box {
                    if (state.text.isEmpty()) Words(hint, style = Theme.type.name, color = Theme.colours.quiet)
                    field()
                }
            },
        )
    }
}

@Composable
private fun FilterChip(filter: AppliedFilter) {
    Row(
        Modifier
            .border(1.dp, Theme.colours.rule, RoundedCornerShape(2.dp))
            .clickable(role = Role.Button, onClick = filter.remove)
            .semantics { onClick(label = "Remove", action = null) }
            .touchable(26.dp)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(filter.label, style = Theme.type.small)
        Words("×", style = Theme.type.small, color = Theme.colours.quiet)
    }
}
