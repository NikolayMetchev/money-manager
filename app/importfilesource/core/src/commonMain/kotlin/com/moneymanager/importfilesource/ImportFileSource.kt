package com.moneymanager.importfilesource

import com.moneymanager.domain.model.importdirectory.ImportDirectory
import com.moneymanager.importfilesource.source.ImportFileSource

/** Resolves an [ImportFileSource] for a configured `ImportDirectory` (local folder or Drive folder). */
interface ImportFileSourceFactory {
    suspend fun create(directory: ImportDirectory): ImportFileSource
}

/** A folder the user can pick as a Google Drive import directory. */
data class ImportFolder(
    val id: String,
    val name: String,
)

/**
 * Browses the user's Google Drive folder hierarchy for the add-directory folder picker, one level at a
 * time. Signs in (requesting the read-only Drive scope) if needed.
 */
interface DriveFolderBrowser {
    /** The id of the My Drive root, used as the starting parent for the "My Drive" root. */
    val rootFolderId: String

    /** Sentinel parent id for the "Shared with me" root (items shared to the user). */
    val sharedWithMeFolderId: String

    /** Lists the immediate subfolders of [parentId] ([rootFolderId] / [sharedWithMeFolderId] = roots). */
    suspend fun listChildFolders(parentId: String): List<ImportFolder>
}
