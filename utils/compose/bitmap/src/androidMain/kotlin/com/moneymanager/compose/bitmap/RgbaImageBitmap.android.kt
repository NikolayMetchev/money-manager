package com.moneymanager.compose.bitmap

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.nio.ByteBuffer

// ARGB_8888 keeps each pixel as red, green, blue, alpha bytes in memory, so the buffer copies in as it is.
@Suppress("ktlint:standard:function-naming")
actual fun rgbaImageBitmap(
    width: Int,
    height: Int,
    rgba: ByteArray,
): ImageBitmap =
    Bitmap
        .createBitmap(width, height, Bitmap.Config.ARGB_8888)
        .apply { copyPixelsFromBuffer(ByteBuffer.wrap(rgba)) }
        .asImageBitmap()
