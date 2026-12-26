package com.moneymanager.screens.look

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import com.moneymanager.pages.frame.Place

/** The colours of a direction, in light or dark, named for what they say. `PaletteTest` checks that they can be read. */
internal class Palette(
    val ground: Color,
    val sheet: Color,
    val chosen: Color,
    val rule: Color,
    val ink: Color,
    val quiet: Color,
    val accent: Color,
    val onAccent: Color,
    val comesIn: Color,
    val wrong: Color,
    val wrongSheet: Color,
    val doubt: Color,
    val doubtSheet: Color,
)

private const val GLARE = 0.05f

/** How well one colour can be read on another, from 1 to 21, as WCAG counts it. */
internal fun contrast(
    one: Color,
    other: Color,
): Float {
    val lighter = maxOf(one.luminance(), other.luminance())
    val darker = minOf(one.luminance(), other.luminance())
    return (lighter + GLARE) / (darker + GLARE)
}

/** The sizes and weights of text. Every style that a figure uses has figures of one width. */
internal class TypeScale(
    val title: TextStyle,
    val answer: TextStyle,
    val longAnswer: TextStyle,
    val heading: TextStyle,
    val name: TextStyle,
    val body: TextStyle,
    val label: TextStyle,
    val amount: TextStyle,
    val asset: TextStyle,
)

/** The typefaces that a direction asks for. Each platform loads them in its own way. */
class Typefaces(
    val display: FontFamily,
    val text: FontFamily,
    val figures: FontFamily,
)

internal enum class Screen { WINDOW, PHONE }

/** One direction: its tokens, and the parts whose form differs. What is on a page, and in which order, is in [Drawing]. */
internal abstract class Look(
    val light: Palette,
    val dark: Palette,
    val type: TypeScale,
    val iconStroke: Float,
) {
    /** The places, the search and the filter by person. In a window [list] and [page] are side by side; a phone has one. */
    @Composable
    abstract fun Frame(
        place: Place,
        list: (@Composable () -> Unit)?,
        page: (@Composable () -> Unit)?,
    )

    @Composable
    abstract fun ListHeading(
        title: String,
        filters: List<String>,
    )

    @Composable
    abstract fun Accounts(groups: List<AccountGroup>)

    /** Payments: every one of them, or those of one account with the balance after each. */
    @Composable
    abstract fun Lines(
        lines: List<Line>,
        earlier: String,
    )

    @Composable
    abstract fun WhatItIs(
        title: String,
        facts: List<String>,
    )

    @Composable
    abstract fun Answer(
        figures: List<Figure>,
        about: String,
    )

    @Composable
    abstract fun VerdictPart(verdict: Verdict)

    @Composable
    abstract fun Sides(
        gave: List<Side>,
        received: List<Side>,
    )

    @Composable
    abstract fun FoldedPart(parts: List<Folded>)

    /** How far a page's parts are from each other and from its edges. */
    @Composable
    abstract fun PageLayout(
        modifier: Modifier,
        parts: @Composable () -> Unit,
    )
}

internal val LocalLook = staticCompositionLocalOf<Look> { error("No look") }
internal val LocalPalette = staticCompositionLocalOf<Palette> { error("No palette") }
internal val LocalScreen = staticCompositionLocalOf { Screen.WINDOW }

internal val colours: Palette
    @Composable get() = LocalPalette.current

internal val type: TypeScale
    @Composable get() = LocalLook.current.type

internal val onPhone: Boolean
    @Composable get() = LocalScreen.current == Screen.PHONE
