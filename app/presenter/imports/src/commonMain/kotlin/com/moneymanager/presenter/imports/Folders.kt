package com.moneymanager.presenter.imports

import com.moneymanager.csvimporter.MY_DRIVE
import com.moneymanager.csvimporter.SHARED_WITH_ME
import com.moneymanager.csvimporter.pathsInside
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.Device
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.importer.addDriveFolder
import com.moneymanager.importer.addLocalFolder
import com.moneymanager.importer.folderName
import com.moneymanager.importer.includePath
import com.moneymanager.importer.leaveOutPath
import com.moneymanager.importer.moveDriveFolder
import com.moneymanager.importer.moveLocalFolder
import com.moneymanager.importer.readablePath
import com.moneymanager.importer.removeFolder
import com.moneymanager.importer.setFolderAccount
import com.moneymanager.importer.setFolderUnasked
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.query.FolderEntry
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SourceItem
import com.moneymanager.query.SourceList
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.SourceState

/** What opens folders outside the database. [drive] is null where Google Drive can't be reached. */
class FolderSources(
    val local: suspend (String) -> ImportFileSource,
    val drive: (suspend (String) -> ImportFileSource)? = null,
)

/** A folder of Google Drive, to choose. A chosen one is named by its whole path, as many folders share a name. */
data class DriveChoice(
    val id: String,
    val name: String,
)

/** The two places that browsing Google Drive starts from. */
val DRIVE_ROOTS: List<DriveChoice> = listOf(DriveChoice(MY_DRIVE, "My Drive"), DriveChoice(SHARED_WITH_ME, "Shared with me"))

/** Such as `My Drive/Statements/2026`, of the folders gone through from one of [DRIVE_ROOTS]. */
fun drivePath(folders: List<DriveChoice>): String = folders.joinToString("/") { it.name }

/** Where a folder is, as seen from this device. */
enum class FolderPlace {
    HERE,
    ELSEWHERE,
    DRIVE,
}

/** A file of a folder that was added, or was kept. */
data class FolderFileLine(
    val path: String,
    val source: Long,
    val about: String,
)

/** A file of a folder that couldn't be read. */
data class NotAddedLine(
    val path: String,
    val reason: String,
)

/** Which account the files of [path] are for when they don't say. The whole folder is the empty path. */
data class FolderAccountLine(
    val path: String,
    val label: String,
    /** Its name, or what goes for it. */
    val says: String,
    val account: Long?,
)

/** What the page of one folder shows. */
data class FolderPage(
    val id: Long,
    val name: String,
    val about: String,
    val place: FolderPlace,
    val notAdded: List<NotAddedLine>,
    val files: List<FolderFileLine>,
    val leftOut: List<String>,
    val accounts: List<FolderAccountLine>,
    /** The accounts that can be chosen, by id. */
    val choices: List<Pair<Long, String>>,
    /** The folders inside it that are known. */
    val inside: List<String>,
    val unasked: Boolean,
) {
    /** Whether this device can look through it. */
    val canLook: Boolean get() = place != FolderPlace.ELSEWHERE
}

/** How many of a folder's files are at another place. */
data class Relocation(
    val there: Int,
    val of: Int,
) {
    val says: String get() = "$there of $of are here"
}

private const val AS_ABOVE = "as above"
private const val NAMED = "the account they name"

/** The folders that are looked through: the page of one, and its settings. */
class FolderPages(
    private val database: LedgerDatabase,
    private val device: () -> Device,
    private val sources: FolderSources? = null,
) {
    /** Whether a folder of Google Drive can be browsed and looked through here. */
    val drive: Boolean get() = sources?.drive != null

    /** Null if it is gone. */
    suspend fun folder(id: Long): FolderPage? {
        val list = SourceQueries(database).listing()
        val entry = list.folders.firstOrNull { it.id == id } ?: return null
        val accounts = reportContext(database).accounts
        val files = list.filesOf(id)
        val notAdded = list.waiting.filter { it.folderId == id }.map { NotAddedLine(it.path, it.reason) }
        val inside = foldersInside(files.map { it.first } + notAdded.map { it.path }, entry)
        val place = placeOf(entry)
        return FolderPage(
            id = id,
            name = entry.name,
            about = about(entry, place, files.map { it.second }),
            place = place,
            notAdded = notAdded,
            files = files.map { [path, item] -> FolderFileLine(path, item.id, fileAbout(item)) },
            leftOut = entry.skipped,
            accounts = (listOf("") + inside).map { path -> accountLine(entry, path) },
            choices = accounts,
            inside = inside,
            unasked = entry.unasked,
        )
    }

    /** Adds the folder at [path], which the device's picker calls [called]. */
    suspend fun addLocal(
        path: String,
        called: String = path,
    ) = database.addLocalFolder(folderName(called), path, device())

    suspend fun addDrive(folder: DriveChoice) = database.addDriveFolder(folder.name, folder.id)

    /** The folders inside [parent] of Google Drive. */
    suspend fun driveFolders(parent: String): List<DriveChoice> {
        val open = checkNotNull(sources?.drive) { "Google Drive can't be reached here" }
        return open(parent).listSubfolders().map { DriveChoice(it.ref, it.name) }
    }

    /** How many files of [folder] are at [place], which is a path, or the id of a folder of Drive. */
    suspend fun relocation(
        folder: Long,
        place: String,
    ): Relocation {
        val entry = entry(folder)
        val open = if (entry.driveId == null) sources?.local else sources?.drive
        checkNotNull(open) { "It can't be looked in here" }
        val known =
            SourceQueries(database)
                .listing()
                .filesOf(folder)
                .map { it.first }
                .toSet()
        val there = pathsInside(place, open)
        return Relocation(known.count { it in there }, known.size)
    }

    /** Says that [folder] is at [path] on this device now. */
    suspend fun move(
        folder: Long,
        path: String,
    ) = database.moveLocalFolder(folder, path, device())

    /** Says that [folder] is the folder [drive] of Google Drive now. */
    suspend fun moveDrive(
        folder: Long,
        drive: DriveChoice,
    ) = database.moveDriveFolder(folder, drive.name, drive.id)

    suspend fun setUnasked(
        folder: Long,
        unasked: Boolean,
    ) = database.setFolderUnasked(folder, unasked)

    suspend fun setAccount(
        folder: Long,
        path: String,
        account: Long?,
    ) = database.setFolderAccount(folder, path, account)

    suspend fun leaveOut(
        folder: Long,
        path: String,
    ) = database.leaveOutPath(folder, path)

    suspend fun include(
        folder: Long,
        path: String,
    ) = database.includePath(folder, path)

    suspend fun remove(folder: Long) = database.removeFolder(folder)

    private suspend fun entry(folder: Long): FolderEntry =
        checkNotNull(SetupQueries(database).folders().firstOrNull { it.id == folder }) { "The folder is gone" }

    private fun placeOf(entry: FolderEntry): FolderPlace =
        when {
            entry.driveId != null -> FolderPlace.DRIVE
            entry.installation == device().installation -> FolderPlace.HERE
            else -> FolderPlace.ELSEWHERE
        }

    private fun about(
        entry: FolderEntry,
        place: FolderPlace,
        items: List<SourceItem>,
    ): String {
        val inUse = items.filter { it.state == SourceState.IN_USE }.distinctBy { it.id }
        val at =
            entry.localPath
                ?.let(::readablePath)
                ?.let { ", at $it" }
                .orEmpty()
        val where =
            when (place) {
                FolderPlace.DRIVE -> "On Google Drive"
                FolderPlace.HERE -> "On this device$at"
                FolderPlace.ELSEWHERE -> "On ${entry.device}$at"
            }
        val days =
            coveredDays(
                inUse.mapNotNull { it.firstDate }.minOrNull(),
                inUse.mapNotNull { it.lastDate }.maxOrNull(),
            )
        return listOfNotNull(where, "${count(inUse.size, "file")} in use", days).joinToString("  ·  ")
    }

    private fun accountLine(
        entry: FolderEntry,
        path: String,
    ): FolderAccountLine {
        val set = entry.accounts.firstOrNull { it.path == path }?.account
        val id = (set?.key as? AccountKey.Linked)?.id
        return FolderAccountLine(
            path,
            if (path.isEmpty()) "Files are for" else "$path/",
            set?.name ?: if (path.isEmpty()) NAMED else AS_ABOVE,
            id,
        )
    }
}

/** Each file of [folder] that has a source, with where it is inside it. */
private fun SourceList.filesOf(folder: Long): List<Pair<String, SourceItem>> =
    sources
        .flatMap { item -> item.places.filter { it.folder == folder }.map { it.path to item } }
        .sortedBy { it.first }

/** The folders inside a folder that are known: those of its files, and those given an account. */
private fun foldersInside(
    files: List<String>,
    entry: FolderEntry,
): List<String> {
    val parents =
        files.flatMap { path ->
            val parts = path.split('/').dropLast(1)
            parts.indices.map { parts.subList(0, it + 1).joinToString("/") }
        }
    return (parents + entry.accounts.map { it.path }.filter { it.isNotEmpty() }).distinct().sorted()
}

private fun fileAbout(item: SourceItem): String =
    listOfNotNull(
        coveredDays(item.firstDate, item.lastDate),
        "Not added yet".takeIf { item.state == SourceState.NOT_ADDED },
        "Removed".takeIf { item.state == SourceState.REMOVED },
        "${count(item.unread, "row")} unread".takeIf { item.unread > 0 },
    ).joinToString("  ·  ")
