package com.moneymanager.compose.bitmap

import androidx.compose.ui.graphics.ImageBitmap

/** An opaque image from [rgba]: [width] × [height] pixels, four bytes each (red, green, blue, alpha), row after row. */
@Suppress("ktlint:standard:function-naming")
expect fun rgbaImageBitmap(
    width: Int,
    height: Int,
    rgba: ByteArray,
): ImageBitmap
