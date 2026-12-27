package com.moneymanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing

/** The sign and colour of a [Standing]. The words are beside it. */
internal class Sign(
    val icon: Icon,
    val color: Color,
    val sheet: Color,
)

@Composable
internal fun Standing.sign(): Sign =
    when (this) {
        Standing.AGREES -> Sign(Icon.TICK, Theme.colours.comesIn, Theme.colours.sheet)
        Standing.DIFFERS -> Sign(Icon.WARNING, Theme.colours.wrong, Theme.colours.wrongSheet)
        Standing.UNEXPLAINED -> Sign(Icon.QUESTION, Theme.colours.doubt, Theme.colours.doubtSheet)
        Standing.NOT_CHECKED -> Sign(Icon.DASH, Theme.colours.quiet, Theme.colours.sheet)
    }

/**
 * Whether what a page shows agrees with what else is known. What is settled is quiet. What isn't has a ground of its
 * own, the [reason] in a sentence, and the [actions] that put it right, the first of them a button.
 */
@Composable
fun Verdict(
    standing: Standing,
    title: String,
    modifier: Modifier = Modifier,
    reason: String = "",
    actions: List<PageAction> = emptyList(),
) {
    val sign = standing.sign()
    if (!standing.needsAttention) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Symbol(sign.icon, sign.color, Modifier.padding(top = 2.dp), 17.dp)
            Column {
                Words(title, style = Theme.type.name, color = sign.color)
                if (reason.isNotEmpty()) Words(reason, style = Theme.type.small, color = Theme.colours.quiet)
                if (actions.isNotEmpty()) Actions(actions)
            }
        }
        return
    }
    Column(modifier.fillMaxWidth().background(sign.sheet)) {
        Rule(color = sign.color, thickness = 2.dp)
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Symbol(sign.icon, sign.color, Modifier.padding(top = 1.dp), 22.dp)
            Column(Modifier.weight(1f)) {
                Words(title, style = Theme.type.heading, color = sign.color)
                if (reason.isNotEmpty()) Words(reason)
                if (actions.isNotEmpty()) Actions(actions, Modifier.padding(top = 10.dp), primary = true)
            }
        }
    }
}
