package com.moneymanager.ui.components

import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard

internal actual suspend fun Clipboard.setText(text: String) {
    setClipEntry(ClipEntry(ClipData.newPlainText("", text)))
}
