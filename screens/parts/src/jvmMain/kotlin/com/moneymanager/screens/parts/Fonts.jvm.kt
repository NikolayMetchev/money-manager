package com.moneymanager.screens.parts

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

internal actual fun fontFamilyOf(
    name: String,
    bytes: ByteArray,
    weight: FontWeight,
): FontFamily = FontFamily(Font(identity = name, data = bytes, weight = weight))
