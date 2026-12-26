package com.moneymanager.pages.wizard

import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.files.appDataDirectory
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** Where a computer keeps its databases: in the app's folder, under a name that is free. */
object AppFolderPlaces : Places {
    override suspend fun newLocation(): String = free(defaultDatabaseFile().name.removeSuffix(".db"))

    override suspend fun locationFor(name: String): String = free(name.replace(Regex("""[\\/:*?"<>|]"""), " ").trim().ifEmpty { "money" })

    private fun free(name: String): String =
        generateSequence(1) { it + 1 }
            .map { Path(appDataDirectory(), if (it == 1) "$name.db" else "$name $it.db") }
            .first { !SystemFileSystem.exists(it) }
            .toString()
}
