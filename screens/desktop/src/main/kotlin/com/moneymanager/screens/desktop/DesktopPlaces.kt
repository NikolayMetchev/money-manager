package com.moneymanager.screens.desktop

import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.files.appDataDirectory
import com.moneymanager.pages.wizard.Places
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.awt.FileDialog
import java.awt.Frame

/** Where this computer keeps its databases: in the app's folder, under a name that is free. */
internal object DesktopPlaces : Places {
    override suspend fun newLocation(): String = free(defaultDatabaseFile().name.removeSuffix(".db"))

    override suspend fun locationFor(name: String): String = free(name.replace(Regex("""[\\/:*?"<>|]"""), " ").trim().ifEmpty { "money" })

    private fun free(name: String): String =
        generateSequence(1) { it + 1 }
            .map { Path(appDataDirectory(), if (it == 1) "$name.db" else "$name $it.db") }
            .first { !SystemFileSystem.exists(it) }
            .toString()
}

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
