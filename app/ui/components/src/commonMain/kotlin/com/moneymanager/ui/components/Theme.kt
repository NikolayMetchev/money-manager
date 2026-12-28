@file:Suppress("MagicNumber") // Colours and sizes are the data itself.

package com.moneymanager.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.presenter.core.Appearance

/** The colours, in light or dark, named for what they say. `PaletteTest` checks that they can be read. */
@Immutable
class Palette(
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

internal val lightPalette =
    Palette(
        ground = Color(0xFFFAF7F0),
        sheet = Color(0xFFFFFDF8),
        chosen = Color(0xFFF0E9DA),
        rule = Color(0xFFD8CFBE),
        ink = Color(0xFF211C16),
        quiet = Color(0xFF665D50),
        accent = Color(0xFF1D5A44),
        onAccent = Color(0xFFFFFFFF),
        comesIn = Color(0xFF1D5A44),
        wrong = Color(0xFF96291D),
        wrongSheet = Color(0xFFF8E7DF),
        doubt = Color(0xFF754E00),
        doubtSheet = Color(0xFFF6EBCF),
    )

internal val darkPalette =
    Palette(
        ground = Color(0xFF191714),
        sheet = Color(0xFF211E1A),
        chosen = Color(0xFF2B2721),
        rule = Color(0xFF423C33),
        ink = Color(0xFFEFE8DB),
        quiet = Color(0xFFB0A696),
        accent = Color(0xFF93CDB3),
        onAccent = Color(0xFF0E2A1F),
        comesIn = Color(0xFF93CDB3),
        wrong = Color(0xFFF5A795),
        wrongSheet = Color(0xFF3B231D),
        doubt = Color(0xFFE5BE73),
        doubtSheet = Color(0xFF342A17),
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

/**
 * The sizes of text. [title], [heading] and [answer] are the display face, which has no arrows: write one only in
 * [small]. Every style that a figure uses has figures of one width.
 */
@Immutable
class TypeScale(
    val title: TextStyle,
    val answer: TextStyle,
    val longAnswer: TextStyle,
    val heading: TextStyle,
    val name: TextStyle,
    val body: TextStyle,
    val small: TextStyle,
    val amount: TextStyle,
    val asset: TextStyle,
)

private const val ONE_WIDTH_FIGURES = "tnum"

private fun typeScale(faces: Typefaces): TypeScale {
    // Letters are placed to a part of a pixel: placed to whole ones, a word looks unevenly spaced on an ordinary screen.
    val every = TextStyle(fontFeatureSettings = ONE_WIDTH_FIGURES, textMotion = TextMotion.Animated)
    val display = every.copy(fontFamily = faces.display, fontWeight = FontWeight.SemiBold)
    val text = every.copy(fontFamily = faces.text)
    val small = every.copy(fontFamily = faces.small)
    return TypeScale(
        title = display.copy(fontSize = 25.sp, lineHeight = 31.sp),
        answer = display.copy(fontSize = 42.sp, lineHeight = 48.sp),
        longAnswer = text.copy(fontSize = 22.sp, lineHeight = 32.sp),
        heading = display.copy(fontSize = 17.sp, lineHeight = 24.sp),
        name = text.copy(fontSize = 15.sp, lineHeight = 21.sp),
        body = text.copy(fontSize = 14.sp, lineHeight = 21.sp),
        small = small.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
        amount = text.copy(fontSize = 15.sp, lineHeight = 21.sp),
        asset = small.copy(fontSize = 11.5.sp, lineHeight = 21.sp),
    )
}

internal val LocalPalette = staticCompositionLocalOf<Palette> { error("No MoneyTheme") }
internal val LocalTypeScale = staticCompositionLocalOf<TypeScale> { error("No MoneyTheme") }
internal val LocalSmallScreen = staticCompositionLocalOf { false }

/** The tokens of the look, inside [MoneyTheme]. */
object Theme {
    val colours: Palette
        @Composable
        @ReadOnlyComposable
        get() = LocalPalette.current

    val type: TypeScale
        @Composable
        @ReadOnlyComposable
        get() = LocalTypeScale.current

    /** Whether the window is as narrow as a phone's: one thing is shown at a time, and fingers need room. */
    val smallScreen: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalSmallScreen.current
}

/** A window narrower than this is a small screen. */
private val SMALL_SCREEN = 600.dp

/**
 * The look of every page (docs/v2/design/ui/look.md), light or dark as [appearance] says. It fills the room it is
 * given, and takes that room's width to say whether the screen is small.
 */
@Composable
fun MoneyTheme(
    appearance: Appearance = Appearance.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark =
        when (appearance) {
            Appearance.SYSTEM -> isSystemInDarkTheme()
            Appearance.LIGHT -> false
            Appearance.DARK -> true
        }
    val colours = if (dark) darkPalette else lightPalette
    val type = typeScale(typefaces)
    BoxWithConstraints(propagateMinConstraints = true) {
        CompositionLocalProvider(
            LocalPalette provides colours,
            LocalTypeScale provides type,
            LocalSmallScreen provides (maxWidth < SMALL_SCREEN),
        ) {
            MaterialTheme(colorScheme(colours, dark), shapes(), typography(type)) {
                CompositionLocalProvider(LocalIndication provides FocusRing(colours.accent, colours.ink), content = content)
            }
        }
    }
}

/** The colours under Material's names, so that what Material draws itself belongs to the look. */
private fun colorScheme(
    colours: Palette,
    dark: Boolean,
): ColorScheme =
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colours.accent,
        onPrimary = colours.onAccent,
        secondary = colours.accent,
        onSecondary = colours.onAccent,
        secondaryContainer = colours.chosen,
        onSecondaryContainer = colours.ink,
        background = colours.ground,
        onBackground = colours.ink,
        surface = colours.ground,
        onSurface = colours.ink,
        surfaceVariant = colours.chosen,
        onSurfaceVariant = colours.quiet,
        surfaceContainerLowest = colours.sheet,
        surfaceContainerLow = colours.sheet,
        surfaceContainer = colours.sheet,
        surfaceContainerHigh = colours.sheet,
        surfaceContainerHighest = colours.sheet,
        outline = colours.quiet,
        outlineVariant = colours.rule,
        error = colours.wrong,
        errorContainer = colours.wrongSheet,
        onErrorContainer = colours.wrong,
    )

private fun shapes(): Shapes {
    val corner = RoundedCornerShape(2.dp)
    return Shapes(extraSmall = corner, small = corner, medium = corner, large = corner, extraLarge = corner)
}

private fun typography(type: TypeScale): Typography =
    Typography(
        headlineSmall = type.title,
        titleLarge = type.title,
        titleMedium = type.heading,
        titleSmall = type.heading,
        bodyLarge = type.name,
        bodyMedium = type.body,
        bodySmall = type.small,
        labelLarge = type.body,
        labelMedium = type.small,
        labelSmall = type.small,
    )
