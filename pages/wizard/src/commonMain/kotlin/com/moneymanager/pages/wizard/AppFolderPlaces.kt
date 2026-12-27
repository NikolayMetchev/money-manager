package com.moneymanager.pages.wizard

import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.files.appDataDirectory
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private const val VERSION_1_NAME = "money_manager.db"

/** Where a computer keeps its databases: in the app's folder, under a name that is free. */
object AppFolderPlaces : Places {
    override suspend fun newLocation(): String = free(defaultDatabaseFile().name.removeSuffix(".db"))

    override suspend fun locationFor(name: String): String = free(name.replace(Regex("""[\\/:*?"<>|]"""), " ").trim().ifEmpty { "money" })

    override val version1: String?
        get() = Path(appDataDirectory(), VERSION_1_NAME).takeIf { SystemFileSystem.exists(it) }?.toString()

    private fun free(name: String): String =
        generateSequence(1) { it + 1 }
            .map { Path(appDataDirectory(), if (it == 1) "$name.db" else "$name $it.db") }
            .first { !SystemFileSystem.exists(it) }
            .toString()
}
