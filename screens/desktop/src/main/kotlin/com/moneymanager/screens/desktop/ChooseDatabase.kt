package com.moneymanager.screens.desktop

import kotlinx.io.files.Path
import java.awt.FileDialog
import java.awt.Frame

/** The system's dialog to choose a file, or where to save one. Null when nothing was chosen. */
internal fun chooseDatabase(
    save: Boolean,
    suggested: String = "money.db",
): String? {
    val dialog = FileDialog(null as Frame?, "Database", if (save) FileDialog.SAVE else FileDialog.LOAD)
    if (save) dialog.file = suggested
    dialog.isVisible = true
    val file = dialog.file ?: return null
    return Path(dialog.directory, file).toString()
}
