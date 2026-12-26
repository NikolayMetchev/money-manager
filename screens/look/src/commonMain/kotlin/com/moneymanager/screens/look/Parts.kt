package com.moneymanager.screens.look

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The smallest height of what a finger touches. */
internal val TOUCH = 48.dp

/** Decimals that are read at a glance. The others are quieter, or left out of a list, which then says so with "…". */
private const val DECIMALS_AT_A_GLANCE = 8

/** Icons grow with the text, up to this. */
private const val LARGEST_ICON = 1.5f

/** From this size of text on, a phone has no room for an amount beside a name. */
private const val LARGE_TYPE = 1.3f

/** What a phone's bar has room for. The place's name is also at the top of its page, in full size. */
private const val LARGEST_IN_BAR = 1.1f

/** Lets a long figure go on in the next line, but only after the decimals that are read at a glance. */
private const val MAY_BREAK = "\u200B"

private val largeType: Boolean
    @Composable get() = onPhone && LocalDensity.current.fontScale >= LARGE_TYPE

@Composable
internal fun Words(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = colours.ink,
    maxLines: Int = Int.MAX_VALUE,
) {
    BasicText(text, modifier, style.copy(color = color), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Symbol(
    icon: Icon,
    color: Color,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val painter = rememberVectorPainter(icon.drawnWith(LocalLook.current.iconStroke, filled = icon == Icon.STAR))
    Box(
        modifier
            .size(size * LocalDensity.current.fontScale.coerceAtMost(LARGEST_ICON))
            .paint(painter, colorFilter = ColorFilter.tint(color)),
    )
}

/** A length that grows with the size of the text. */
@Composable
internal fun TextUnit.asDp(): Dp = with(LocalDensity.current) { toDp() }

/** A figure with its asset in a column of its own, so figures under each other line up. */
@Composable
internal fun FigureText(
    figure: Figure,
    modifier: Modifier = Modifier,
    style: TextStyle = type.amount,
    assetStyle: TextStyle = type.asset,
    whole: Boolean = false,
    color: Color = if (figure.comesIn) colours.comesIn else colours.ink,
    quiet: Color = colours.quiet,
) {
    val length = figure.number.substringBefore('.').length + 1 + DECIMALS_AT_A_GLANCE
    val goesOn = if (largeType) "\n" else MAY_BREAK
    val number =
        buildAnnotatedString {
            val shown = figure.number.take(length)
            // A display face draws a minus as thin as a hair.
            val sign = shown.takeWhile { !it.isDigit() }
            withStyle(SpanStyle(fontFamily = type.amount.fontFamily)) { append(sign) }
            append(shown.drop(sign.length))
            if (figure.number.length > length) {
                withStyle(SpanStyle(color = quiet)) { append(if (whole) goesOn + figure.number.drop(length) else "…") }
            }
        }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(number, Modifier.alignByBaseline().weight(1f, fill = false), style.copy(color = color), softWrap = whole)
        Words(figure.asset, assetStyle, Modifier.alignByBaseline().widthIn(min = 30.sp.asDp()), quiet, maxLines = 1)
    }
}

/** What something is called, with its amounts at the end of the line, or under it when the type is large. */
@Composable
internal fun NameAndAmounts(
    space: Dp,
    modifier: Modifier = Modifier,
    amounts: @Composable ColumnScope.() -> Unit,
    name: @Composable ColumnScope.() -> Unit,
) {
    if (largeType) {
        Column(modifier) {
            name()
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, content = amounts)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(space)) {
            Column(Modifier.weight(1f), content = name)
            Column(horizontalAlignment = Alignment.End, content = amounts)
        }
    }
}

/** A part of an amount: what it was for, and how much. */
@Composable
internal fun PartOfAmount(
    what: String,
    figure: Figure,
    modifier: Modifier = Modifier,
    style: TextStyle = type.amount,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Words(what, type.label, Modifier.weight(1f).alignByBaseline(), colours.quiet)
        FigureText(figure, Modifier.alignByBaseline(), style, whole = true, color = colours.quiet)
    }
}

/** The name of a place in a phone's bar, which stays as wide as the bar allows. */
@Composable
internal fun BarLabel(
    title: String,
    style: TextStyle,
    color: Color,
) {
    val scale = LocalDensity.current.fontScale
    Words(title, style.copy(fontSize = style.fontSize * (scale.coerceAtMost(LARGEST_IN_BAR) / scale)), color = color, maxLines = 1)
}

@Composable
internal fun Rule(
    modifier: Modifier = Modifier,
    color: Color = colours.rule,
    thickness: Dp = 1.dp,
) {
    Box(modifier.fillMaxWidth().height(thickness).background(color))
}

@Composable
internal fun UprightRule() {
    Box(Modifier.fillMaxHeight().width(1.dp).background(colours.rule))
}

/** At least as high as a finger needs on a phone, and as [window] elsewhere. */
@Composable
internal fun Modifier.touchable(window: Dp): Modifier = heightIn(min = if (onPhone) TOUCH else window)

/** The sign and colour of a [Standing]. The words are beside it. */
internal class Sign(
    val icon: Icon,
    val color: Color,
    val sheet: Color,
)

@Composable
internal fun Standing.sign(): Sign =
    when (this) {
        Standing.AGREES -> Sign(Icon.TICK, colours.comesIn, colours.sheet)
        Standing.DIFFERS -> Sign(Icon.WARNING, colours.wrong, colours.wrongSheet)
        Standing.UNEXPLAINED -> Sign(Icon.QUESTION, colours.doubt, colours.doubtSheet)
        Standing.NOT_CHECKED -> Sign(Icon.DASH, colours.quiet, colours.sheet)
    }

internal val Standing.needsAttention get() = this == Standing.DIFFERS || this == Standing.UNEXPLAINED
