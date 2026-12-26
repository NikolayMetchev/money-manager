package com.moneymanager.screens.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/** The device's own way back, such as a phone's button or a browser's arrow. A front end without one leaves it out. */
val LocalSystemBack = compositionLocalOf<@Composable (enabled: Boolean, back: () -> Unit) -> Unit> { { _, _ -> } }

/** Calls [back] when the device's own way back is used, while [enabled]. */
@Composable
fun SystemBack(
    enabled: Boolean,
    back: () -> Unit,
) {
    LocalSystemBack.current(enabled, back)
}

/** Whether a finger is what touches the screen, however wide it is: a tablet, or a phone held sideways. */
val LocalFingers = staticCompositionLocalOf { false }

/** What to say before something is downloaded from a provider, where that usually fails. Null where it works. */
val LocalDownloadNotice = compositionLocalOf<String?> { null }

/** Says [LocalDownloadNotice], where there is one. */
@Composable
fun DownloadNotice() {
    LocalDownloadNotice.current?.let { Remark(it) }
}
