package com.moneymanager.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.presenter.parts.PageAction

/** A page: its parts under each other, apart from each other and from the edges, and scrolled together. */
@Composable
fun PageColumn(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val small = Theme.smallScreen
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (small) 20.dp else 36.dp, vertical = if (small) 8.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (small) 16.dp else 14.dp),
        content = content,
    )
}

/** The least room that a name is squeezed into by what can be done beside it. */
private val NAME_ROOM = 180.dp

/**
 * What a page is about: its name, the facts that tell it from others, and what can be done with it. [back] is drawn
 * before the name, where there is somewhere to go back to.
 */
@Composable
fun PageHeading(
    title: String,
    modifier: Modifier = Modifier,
    facts: List<String> = emptyList(),
    actions: List<PageAction> = emptyList(),
    back: PageAction? = null,
) {
    // What can be done goes under the name where it would leave the name too little room.
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.widthIn(min = NAME_ROOM).weight(1f)) {
            if (back != null) BackMark(back)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Words(title, Modifier.semantics { heading() }, Theme.type.title)
                if (facts.isNotEmpty()) {
                    Words(facts.joinToString("  ·  "), style = Theme.type.small, color = Theme.colours.quiet)
                }
            }
        }
        Actions(actions)
    }
}

@Composable
private fun BackMark(back: PageAction) {
    Box(
        Modifier
            .clickable(enabled = back.enabled, role = Role.Button, onClick = back.run)
            .semantics { contentDescription = back.label }
            .touchable(34.dp)
            .width(32.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        // Level with the middle of the name's first line.
        Symbol(Icon.LEFT, Theme.colours.accent, Modifier.padding(top = 7.dp), size = 20.dp)
    }
}

/** A part with a heading of its own and a black line under it. [aside] is said at the line's other end. */
@Composable
fun Section(
    title: String,
    modifier: Modifier = Modifier,
    aside: String = "",
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier) {
        Row(Modifier.padding(bottom = 5.dp)) {
            Words(title, Modifier.weight(1f).alignByBaseline().semantics { heading() }, Theme.type.heading)
            Words(aside, Modifier.alignByBaseline(), Theme.type.small, Theme.colours.quiet)
        }
        Rule(color = Theme.colours.ink)
        content()
    }
}

/**
 * A line that can be opened in place, such as "Why" or "4 that are empty". It [says] what is inside while it is closed.
 */
@Composable
fun Folded(
    title: String,
    open: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    says: String = "",
    /** For a title that is a name, such as a folder's or an employer's, which takes the room it needs. */
    named: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open") { onToggle(!open) }
                .touchable(40.dp)
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (named) {
                // The name takes what it needs and wraps when that is too much, and what it says follows it, on a line
                // of its own where there is no room beside.
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Words(title, style = Theme.type.heading)
                    Words(says, style = Theme.type.small, color = Theme.colours.quiet)
                }
            } else {
                Words(title, Modifier.width(96.sp.asDp()), Theme.type.heading)
                Words(says, Modifier.weight(1f), Theme.type.small, Theme.colours.quiet)
            }
            Symbol(if (open) Icon.DOWN else Icon.RIGHT, Theme.colours.quiet, size = 14.dp)
        }
        if (open) content()
        Rule()
    }
}

/** One of a few, all in sight: tabs such as "Transactions" and "About", or the answers to a question. */
@Composable
fun <T> Choices(
    options: List<T>,
    chosen: T?,
    onChoose: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    upright: Boolean = false,
    enabled: Boolean = true,
    writes: Boolean = false,
) {
    val choosable = enabled && offered(writes)
    val one: @Composable (T) -> Unit = { option ->
        val isChosen = option == chosen
        Row(
            Modifier
                .alpha(if (choosable) 1f else DISABLED_ALPHA)
                .selectable(selected = isChosen, enabled = choosable, role = Role.RadioButton) { onChoose(option) }
                .touchable(30.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = if (isChosen) Theme.colours.accent else Theme.colours.quiet
            Symbol(if (isChosen) Icon.CHOSEN_CIRCLE else Icon.CIRCLE, color, size = 16.dp)
            Words(label(option))
        }
    }
    if (upright) {
        Column(modifier) { options.forEach { one(it) } }
    } else {
        // They go on to the next line where large type leaves no room beside each other.
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) { options.forEach { one(it) } }
    }
}
