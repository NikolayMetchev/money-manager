package com.moneymanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction

internal const val DISABLED_ALPHA = 0.45f

/** The one button of a form or a problem: it has the app's own colour. */
@Composable
fun PrimaryButton(
    action: PageAction,
    modifier: Modifier = Modifier,
) {
    val choosable = action.choosable
    Box(
        modifier
            .alpha(if (choosable) 1f else DISABLED_ALPHA)
            .clip(RoundedCornerShape(2.dp))
            .background(Theme.colours.accent)
            .clickable(enabled = choosable, role = Role.Button, onClick = action.run)
            .touchable(34.dp)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Words(action.label, color = Theme.colours.onAccent)
    }
}

/** Every other thing that can be done: words in the app's colour. */
@Composable
fun TextAction(
    action: PageAction,
    modifier: Modifier = Modifier,
) {
    val choosable = action.choosable
    Box(
        modifier
            .alpha(if (choosable) 1f else DISABLED_ALPHA)
            .clickable(enabled = choosable, role = Role.Button, onClick = action.run)
            .touchable(30.dp)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Words(action.label, color = Theme.colours.accent)
    }
}

/** Several [TextAction]s side by side, the first as a [PrimaryButton] if [primary]. */
@Composable
internal fun Actions(
    actions: List<PageAction>,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    // More actions than fit a narrow pane go on to the next line.
    FlowRow(modifier, Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        actions.forEachIndexed { index, action ->
            if (primary && index == 0) PrimaryButton(action) else TextAction(action)
        }
    }
}
