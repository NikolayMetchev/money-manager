package com.moneymanager

import com.moneymanager.compose.filepicker.withFileDialog
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.io.files.Path
import java.awt.EventQueue
import java.awt.FileDialog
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
): String? =
    // It has to be disposed of: one that is only hidden keeps AWT, and so the process, running after the window closed.
    withFileDialog(title, if (save) FileDialog.SAVE else FileDialog.LOAD) { dialog ->
        if (save) dialog.file = suggested
        dialog.isVisible = true
        dialog.file?.let { Path(dialog.directory, it).toString() }
    }
