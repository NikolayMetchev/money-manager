package com.moneymanager.screens.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** The smallest height of what a finger touches. */
internal val TOUCH = 48.dp

/** From this size of text on, a phone has no room for an amount beside a name. */
private const val LARGE_TYPE = 1.3f

internal val largeType: Boolean
    @Composable get() = Theme.smallScreen && LocalDensity.current.fontScale >= LARGE_TYPE

/** Text in the colour and style of the look. */
@Composable
fun Words(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Theme.type.body,
    color: Color = Theme.colours.ink,
    maxLines: Int = Int.MAX_VALUE,
) {
    // In large type a line that was kept to one would lose its end, so it goes on in the next.
    val lines = if (LocalDensity.current.fontScale >= LARGE_TYPE) Int.MAX_VALUE else maxLines
    BasicText(text, modifier, style.copy(color = color), maxLines = lines, overflow = TextOverflow.Ellipsis)
}

/** A hairline, or the black line under a heading. */
@Composable
fun Rule(
    modifier: Modifier = Modifier,
    color: Color = Theme.colours.rule,
    thickness: Dp = 1.dp,
) {
    Box(modifier.fillMaxWidth().height(thickness).background(color))
}

/** The line between two things side by side. Their row needs `height(IntrinsicSize.Min)` or a height of its own. */
@Composable
fun UprightRule(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxHeight().width(1.dp).background(Theme.colours.rule))
}

/** At least as high as a finger needs on a phone or where [LocalFingers] touch, and as [window] elsewhere. */
@Composable
fun Modifier.touchable(window: Dp): Modifier = heightIn(min = if (Theme.smallScreen || LocalFingers.current) TOUCH else window)

/** A length that grows with the size of the text. */
@Composable
internal fun TextUnit.asDp(): Dp = with(LocalDensity.current) { toDp() }

/** The room that words need: this much in type of the normal size, and more in larger. */
@Composable
fun Dp.forType(): Dp = this * LocalDensity.current.fontScale.coerceAtLeast(1f)
