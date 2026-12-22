package com.moneymanager.screens.parts

import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import java.nio.ByteBuffer
import android.graphics.fonts.Font as PlatformFont
import android.graphics.fonts.FontFamily as PlatformFontFamily
import androidx.compose.ui.text.font.Typeface as ComposeTypeface

internal actual fun fontFamilyOf(
    name: String,
    bytes: ByteArray,
    weight: FontWeight,
): FontFamily {
    val buffer = ByteBuffer.allocateDirect(bytes.size).put(bytes)
    buffer.flip()
    val family = PlatformFontFamily.Builder(PlatformFont.Builder(buffer).build()).build()
    return FontFamily(ComposeTypeface(Typeface.CustomFallbackBuilder(family).build()))
}
