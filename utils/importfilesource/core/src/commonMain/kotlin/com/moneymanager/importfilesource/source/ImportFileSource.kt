package com.moneymanager.importfilesource.source

/** A file found in an import directory. [ref] uniquely identifies the file within its folder. */
data class ImportFileEntry(
    val ref: String,
    val name: String,
    val lastModifiedEpochMs: Long?,
    val sizeBytes: Long? = null,
    /**
     * A server-provided content hash (e.g. Google Drive's md5Checksum). When present and unchanged
     * since the last import, the scanner can skip downloading the file entirely. Null for backends
     * with no cheap server-side hash (e.g. local folders), which fall back to download + sha256.
     */
    val remoteContentHash: String? = null,
)

/** An immediate subfolder of an import directory. [ref] opens it (a path / Drive folder id). */
data class ImportSubfolder(
    val ref: String,
    val name: String,
)

/**
 * Read-only view of an import directory's files. Backends list a folder and fetch a file's raw bytes;
 * they hold no database state. One instance is bound to one configured directory (its folder is
 * implicit), so callers pass only file refs.
 */
interface ImportFileSource {
    /** Lists the files directly in the bound directory (non-recursive). */
    suspend fun list(): List<ImportFileEntry>

    /** Lists the immediate subfolders of the bound directory (for tree traversal when adding). */
    suspend fun listSubfolders(): List<ImportSubfolder>

    /** Downloads the raw bytes of the file identified by [fileRef] (from [ImportFileEntry.ref]). */
    suspend fun download(fileRef: String): ByteArray
}
