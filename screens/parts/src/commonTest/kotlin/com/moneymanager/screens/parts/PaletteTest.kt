package com.moneymanager.screens.parts

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertTrue

/** What WCAG AA asks of text of any size. */
private const val READABLE = 4.5f

class PaletteTest {
    @Test
    fun every_text_can_be_read_on_every_ground_it_is_put_on() {
        for ([mode, palette] in listOf("light" to lightPalette, "dark" to darkPalette)) {
            for ([name, contrast] in palette.contrasts()) {
                assertTrue(contrast >= READABLE, "$mode, $name: $contrast")
            }
        }
    }

    private fun Palette.contrasts(): List<Pair<String, Float>> {
        val texts: List<Pair<String, Color>> =
            listOf("ink" to ink, "quiet" to quiet, "accent" to accent, "comesIn" to comesIn, "wrong" to wrong, "doubt" to doubt)
        val grounds = listOf("ground" to ground, "sheet" to sheet, "chosen" to chosen)
        return texts.flatMap { [text, color] -> grounds.map { [name, on] -> "$text on $name" to contrast(color, on) } } +
            listOf(
                "onAccent on accent" to contrast(onAccent, accent),
                "ink on wrongSheet" to contrast(ink, wrongSheet),
                "quiet on wrongSheet" to contrast(quiet, wrongSheet),
                "wrong on wrongSheet" to contrast(wrong, wrongSheet),
                "doubt on doubtSheet" to contrast(doubt, doubtSheet),
            )
    }
}
