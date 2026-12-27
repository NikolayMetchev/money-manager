package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.presenter.parts.Figure

/** Decimals that are read at a glance. The others are quieter, or left out of a list, which then says so with "…". */
private const val DECIMALS_AT_A_GLANCE = 8

/** Lets a long figure go on in the next line, but only after the decimals that are read at a glance. */
private const val MAY_BREAK = "\u200B"

/**
 * An amount, with its asset in a column of its own behind it, so that figures under each other line up. A long one is
 * cut with "…" in a list, and shown [whole] on a page. [struck] is for what didn't happen.
 */
@Composable
fun AmountText(
    figure: Figure,
    modifier: Modifier = Modifier,
    style: TextStyle = Theme.type.amount,
    assetStyle: TextStyle = Theme.type.asset,
    whole: Boolean = false,
    struck: Boolean = false,
    color: Color = if (figure.comesIn && !struck) Theme.colours.comesIn else Theme.colours.ink,
    quiet: Color = Theme.colours.quiet,
) {
    val point = figure.number.indexOf('.')
    val length = if (point < 0) figure.number.length else point + 1 + DECIMALS_AT_A_GLANCE
    val goesOn = if (largeType) "\n" else MAY_BREAK
    val amountFamily = Theme.type.amount.fontFamily
    val number =
        buildAnnotatedString {
            val shown = figure.number.take(length)
            // The display face draws a minus as thin as a hair.
            val sign = shown.takeWhile { !it.isDigit() }
            withStyle(SpanStyle(fontFamily = amountFamily)) { append(sign) }
            append(shown.drop(sign.length))
            if (figure.number.length > length) {
                withStyle(SpanStyle(color = quiet)) { append(if (whole) goesOn + figure.number.drop(length) else "…") }
            }
        }
    val line = if (struck) TextDecoration.LineThrough else TextDecoration.None
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(
            number,
            Modifier.alignByBaseline().weight(1f, fill = false),
            style.copy(color = color, textDecoration = line),
            softWrap = whole,
        )
        Words(figure.asset, Modifier.alignByBaseline().widthIn(min = 30.sp.asDp()), assetStyle, quiet, maxLines = 1)
    }
}

/** A part of an amount: what it was for, and how much. */
@Composable
fun AmountPart(
    what: String,
    figure: Figure,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Words(what, Modifier.weight(1f).alignByBaseline(), Theme.type.small, Theme.colours.quiet)
        AmountText(
            figure,
            Modifier.alignByBaseline(),
            Theme.type.amount.copy(fontSize = 13.sp),
            whole = true,
            color = Theme.colours.quiet,
        )
    }
}

/**
 * The figure that a page is opened for, and what it is [about]. Several, as of an account that holds several assets,
 * are under each other and smaller.
 */
@Composable
fun Answer(
    figures: List<Figure>,
    modifier: Modifier = Modifier,
    about: String = "",
) {
    if (figures.size == 1 && !Theme.smallScreen) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            AmountText(figures.single(), Modifier.alignByBaseline(), Theme.type.answer, Theme.type.name, whole = true)
            Words(about, Modifier.alignByBaseline(), Theme.type.small, Theme.colours.quiet)
        }
        return
    }
    Column(modifier) {
        val style = if (figures.size > 1) Theme.type.longAnswer else Theme.type.answer
        figures.forEach { AmountText(it, style = style, assetStyle = Theme.type.name, whole = true) }
        Words(about, Modifier.padding(top = 2.dp), Theme.type.small, Theme.colours.quiet)
    }
}
