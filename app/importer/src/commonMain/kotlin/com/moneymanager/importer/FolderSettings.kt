package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.isSkippedFolderPath
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.Device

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
 * is. Returns its id.
 */
suspend fun LedgerDatabase.addLocalFolder(
    name: String,
    path: String,
    device: Device,
): Long {
    require(name.isNotBlank()) { "The folder needs a name" }
    require(path.isNotBlank()) { "The folder needs a place" }
    return transactionWithResult {
        val foldersReads = read.importFoldersQueries
        val foldersWrites = write.importFoldersQueries
        foldersWrites.registerDevice(device.installation, device.name)
        val there = foldersReads.localFoldersForDevice(device.installation).awaitAsList().firstOrNull { it.path == path }
        if (there != null) return@transactionWithResult there.id
        val id = foldersReads.deviceByInstallation(device.installation).awaitAsOne().id
        foldersWrites.insertFolder(name.trim())
        val folder = read.ledgerQueries.lastId().awaitAsOne()
        foldersWrites.saveLocalFolder(folder, id, path)
        folder
    }
}

/** Adds a folder of Google Drive, by the id that Drive gives it. One that is there already only takes [name]. */
suspend fun LedgerDatabase.addDriveFolder(
    name: String,
    driveId: String,
) {
    require(name.isNotBlank()) { "The folder needs a name" }
    require(driveId.isNotBlank()) { "The folder needs a place" }
    transaction {
        val foldersReads = read.importFoldersQueries
        val foldersWrites = write.importFoldersQueries
        val there = foldersReads.driveFolders().awaitAsList().firstOrNull { it.drive_id == driveId }
        if (there != null) {
            foldersWrites.renameFolder(name.trim(), there.id)
            return@transaction
        }
        foldersWrites.insertFolder(name.trim())
        foldersWrites.saveDriveFolder(read.ledgerQueries.lastId().awaitAsOne(), driveId)
    }
}

/** Says that the folder [folder] is at [path] on [device] now, whichever device had it. */
suspend fun LedgerDatabase.moveLocalFolder(
    folder: Long,
    path: String,
    device: Device,
) {
    require(path.isNotBlank()) { "The folder needs a place" }
    changingFolder {
        val foldersReads = read.importFoldersQueries
        val foldersWrites = write.importFoldersQueries
        foldersWrites.registerDevice(device.installation, device.name)
        val id = foldersReads.deviceByInstallation(device.installation).awaitAsOne().id
        foldersWrites.saveLocalFolder(folder, id, path)
    }
}

/** Says that [folder] is the folder [driveId] of Google Drive now, which is called [name]. */
suspend fun LedgerDatabase.moveDriveFolder(
    folder: Long,
    name: String,
    driveId: String,
) {
    require(name.isNotBlank()) { "The folder needs a name" }
    require(driveId.isNotBlank()) { "The folder needs a place" }
    changingFolder {
        write.importFoldersQueries.saveDriveFolder(folder, driveId)
        write.importFoldersQueries.renameFolder(name.trim(), folder)
    }
}

/** Stops looking in [folder]. What came from it stays. */
suspend fun LedgerDatabase.removeFolder(folder: Long) {
    changingFolder { write.importFoldersQueries.removeFolder(folder) }
}

/** Whether new files of [folder] are added without asking. */
suspend fun LedgerDatabase.setFolderUnasked(
    folder: Long,
    unasked: Boolean,
) {
    changingFolder {
        if (unasked) write.importFoldersQueries.setFolderUnasked(folder) else write.importFoldersQueries.clearFolderUnasked(folder)
    }
}

/**
 * The account that the files at [path] in [folder] are for, when they don't say. [path] is empty for the whole folder.
 * With none, they are for that of the folder around them.
 */
suspend fun LedgerDatabase.setFolderAccount(
    folder: Long,
    path: String,
    account: Long?,
) {
    changingFolder {
        if (account == null) {
            write.importFoldersQueries.clearFolderAccount(folder, path)
        } else {
            write.importFoldersQueries.setFolderAccount(folder, path, account)
        }
    }
}

/** Leaves the file or folder at [path] in [folder] out: it is no longer new, and isn't fetched again. */
suspend fun LedgerDatabase.leaveOutPath(
    folder: Long,
    path: String,
) {
    require(path.isNotBlank()) { "A whole folder is removed, not left out" }
    changingFolder {
        write.importFoldersQueries.skipFolderPath(folder, path)
        read.importFoldersQueries
            .notAdded(folder)
            .awaitAsList()
            .filter { it.path == path || it.path.startsWith("$path/") }
            .forEach { write.importFoldersQueries.forgetNotAdded(folder, it.file_key) }
    }
}

/** Looks at [path] in [folder] again at the next look. */
suspend fun LedgerDatabase.includePath(
    folder: Long,
    path: String,
) {
    changingFolder { write.importFoldersQueries.unskipFolderPath(folder, path) }
}

private suspend fun LedgerDatabase.changingFolder(change: suspend () -> Unit) {
    transaction {
        change()
    }
}

/** Keeps that the file at [path] in [folder] wasn't added, so that it is shown as waiting. */
suspend fun LedgerDatabase.rememberNotAdded(
    folder: Long,
    key: String,
    path: String,
    version: String,
    checksum: String,
    readers: String,
    reason: String,
): Unit =
    transaction {
        // A scan may have listed the file before it was left out.
        if (isSkippedFolderPath(folder, path)) return@transaction
        val old = read.importFoldersQueries.notAddedFile(folder, key).awaitAsOneOrNull()
        val now = listOf(path, version, checksum, readers, reason)
        if (old?.let { listOf(it.path, it.version, it.checksum, it.readers, it.reason) } != now) {
            write.importFoldersQueries.rememberNotAdded(folder, key, path, version, checksum, readers, reason)
        }
    }

/** The files of [folder] that weren't added and aren't among [seen] any more no longer wait. */
suspend fun LedgerDatabase.forgetNotAddedBut(
    folder: Long,
    seen: Set<String>,
): Unit =
    transaction {
        val gone =
            read.importFoldersQueries
                .notAdded(folder)
                .awaitAsList()
                .filter { it.file_key !in seen }
        gone.forEach { write.importFoldersQueries.forgetNotAdded(folder, it.file_key) }
    }

/** Keeps that the file that [source] is waits to be told its account. */
suspend fun LedgerDatabase.awaitAccount(source: Long): Unit = changingFolder { write.filesQueries.awaitAccount(source) }
