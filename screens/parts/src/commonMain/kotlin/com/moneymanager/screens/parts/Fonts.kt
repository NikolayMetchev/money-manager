package com.moneymanager.screens.parts

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/** A family of one font, from the bytes of its file. Each platform loads it in its own way. */
internal expect fun fontFamilyOf(
    name: String,
    bytes: ByteArray,
    weight: FontWeight,
): FontFamily

/** The typefaces of the look: [display] for titles and answers, [text] for names and amounts, [small] for the rest. */
internal class Typefaces(
    val display: FontFamily,
    val text: FontFamily,
    val small: FontFamily,
)

// Loaded once: decoding a font takes a while, and Compose tells fonts apart by the object.
internal val typefaces: Typefaces by lazy {
    Typefaces(
        display = fontFamilyOf("NotoSerifDisplay-SemiBold", GeneratedFonts.NOTO_SERIF_DISPLAY, FontWeight.SemiBold),
        text = fontFamilyOf("NotoSerif-Regular", GeneratedFonts.NOTO_SERIF, FontWeight.Normal),
        small = fontFamilyOf("Inter-Regular", GeneratedFonts.INTER, FontWeight.Normal),
    )
}
