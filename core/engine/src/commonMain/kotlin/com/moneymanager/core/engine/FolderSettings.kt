package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.Device

// Folders arrange where files are found, so what is done here has no history: changing it back is the undo.

/** The last part of what a folder is called: a computer gives its whole path, and a phone the folder's own name. */
fun folderName(called: String): String =
    called
        .trimEnd('/', '\\')
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .ifEmpty { called }

/** [path] where it means something to a person, which the address that a phone's picker gives doesn't. */
fun readablePath(path: String): String? = path.takeUnless { it.startsWith("content:") }

/**
 * Adds a folder on [device]'s own disk, to be looked through for new files. A folder that is there already is left as it
 * is.
 */
suspend fun MoneyManagerDatabase.addLocalFolder(
    name: String,
    path: String,
    device: Device,
) {
    require(name.isNotBlank()) { "The folder needs a name" }
    require(path.isNotBlank()) { "The folder needs a place" }
    transaction {
        val folders = importFoldersQueries
        folders.registerDevice(device.installation, device.name)
        if (folders.localFoldersForDevice(device.installation).awaitAsList().any { it.path == path }) return@transaction
        val id = folders.deviceByInstallation(device.installation).awaitAsOne().id
        folders.insertFolder(name.trim())
        folders.saveLocalFolder(ledgerQueries.lastId().awaitAsOne(), id, path)
        ledgerQueries.renewMark()
    }
}

/** Adds a folder of Google Drive, by the id that Drive gives it. One that is there already is left as it is. */
suspend fun MoneyManagerDatabase.addDriveFolder(
    name: String,
    driveId: String,
) {
    require(name.isNotBlank()) { "The folder needs a name" }
    require(driveId.isNotBlank()) { "The folder needs a place" }
    transaction {
        val folders = importFoldersQueries
        if (folders.driveFolders().awaitAsList().any { it.drive_id == driveId }) return@transaction
        folders.insertFolder(name.trim())
        folders.saveDriveFolder(ledgerQueries.lastId().awaitAsOne(), driveId)
        ledgerQueries.renewMark()
    }
}

/** Says that the folder [folder] is at [path] on [device] now, whichever device had it. */
suspend fun MoneyManagerDatabase.moveLocalFolder(
    folder: Long,
    path: String,
    device: Device,
) {
    require(path.isNotBlank()) { "The folder needs a place" }
    changingFolder {
        val folders = importFoldersQueries
        folders.registerDevice(device.installation, device.name)
        val id = folders.deviceByInstallation(device.installation).awaitAsOne().id
        folders.saveLocalFolder(folder, id, path)
    }
}

/** Says that [folder] is the folder [driveId] of Google Drive now. */
suspend fun MoneyManagerDatabase.moveDriveFolder(
    folder: Long,
    driveId: String,
) {
    require(driveId.isNotBlank()) { "The folder needs a place" }
    changingFolder { importFoldersQueries.saveDriveFolder(folder, driveId) }
}

/** Stops looking in [folder]. What came from it stays. */
suspend fun MoneyManagerDatabase.removeFolder(folder: Long) {
    changingFolder { importFoldersQueries.removeFolder(folder) }
}

/** Whether new files of [folder] are added without asking. */
suspend fun MoneyManagerDatabase.setFolderUnasked(
    folder: Long,
    unasked: Boolean,
) {
    changingFolder {
        if (unasked) importFoldersQueries.setFolderUnasked(folder) else importFoldersQueries.clearFolderUnasked(folder)
    }
}

/**
 * The account that the files at [path] in [folder] are for, when they don't say. [path] is empty for the whole folder.
 * With none, they are for that of the folder around them.
 */
suspend fun MoneyManagerDatabase.setFolderAccount(
    folder: Long,
    path: String,
    account: Long?,
) {
    changingFolder {
        if (account == null) {
            importFoldersQueries.clearFolderAccount(folder, path)
        } else {
            importFoldersQueries.setFolderAccount(folder, path, account)
        }
    }
}

/** Leaves the file or folder at [path] in [folder] out: it is no longer new, and isn't fetched again. */
suspend fun MoneyManagerDatabase.leaveOutPath(
    folder: Long,
    path: String,
) {
    require(path.isNotBlank()) { "A whole folder is removed, not left out" }
    changingFolder {
        importFoldersQueries.skipFolderPath(folder, path)
        importFoldersQueries
            .notAdded(folder)
            .awaitAsList()
            .filter { it.path == path || it.path.startsWith("$path/") }
            .forEach { importFoldersQueries.forgetNotAdded(folder, it.file_key) }
    }
}

/** Looks at [path] in [folder] again at the next look. */
suspend fun MoneyManagerDatabase.includePath(
    folder: Long,
    path: String,
) {
    changingFolder { importFoldersQueries.unskipFolderPath(folder, path) }
}

private suspend fun MoneyManagerDatabase.changingFolder(change: suspend () -> Unit) {
    transaction {
        change()
        ledgerQueries.renewMark()
    }
}
