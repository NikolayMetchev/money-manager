package com.moneymanager

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.io.files.Path
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The system's dialog to choose a file, or where to save one. Null when nothing was chosen. */
internal suspend fun chooseDatabase(
    save: Boolean,
    suggested: String = "money.db",
    title: String = "Database",
): String? =
    suspendCancellableCoroutine { continuation ->
        // Deferred to its own AWT event: the dialog is modal, so showing it from inside a running coroutine
        // re-enters Compose's dispatcher and crashes it.
        EventQueue.invokeLater {
            runCatching { showDialog(save, suggested, title) }
                .onSuccess { continuation.resume(it) }
                .onFailure { continuation.resumeWithException(it) }
        }
    }

private fun showDialog(
    save: Boolean,
    suggested: String,
    title: String,
): String? {
    val dialog = FileDialog(null as Frame?, title, if (save) FileDialog.SAVE else FileDialog.LOAD)
    if (save) dialog.file = suggested
    dialog.isVisible = true
    val file = dialog.file ?: return null
    return Path(dialog.directory, file).toString()
}
