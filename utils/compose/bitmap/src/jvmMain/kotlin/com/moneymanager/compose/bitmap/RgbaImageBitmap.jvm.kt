package com.moneymanager.compose.bitmap

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

private const val RGBA_BYTES = 4

@Suppress("ktlint:standard:function-naming")
actual fun rgbaImageBitmap(
    width: Int,
    height: Int,
    rgba: ByteArray,
): ImageBitmap =
    Image
        .makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE), rgba, width * RGBA_BYTES)
        .toComposeImageBitmap()
