package com.moneymanager.core.db

import com.moneymanager.files.absolutePath
import com.moneymanager.files.isRegularFile
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

// What the platforms that keep a database in a file share.

private val SQLITE_HEADER = "SQLite format 3\u0000".encodeToByteArray()

internal fun absoluteLocation(location: String): String = absolutePath(Path(location)).toString()

/** Whether there is a file at [path]. Anything else there, such as a folder, can be neither opened nor replaced. */
internal fun ledgerFileExists(path: Path): Boolean {
    if (isRegularFile(path)) return true
    if (SystemFileSystem.exists(path)) throw LedgerOpenException("This file is not a Money Manager database.")
    return false
}

/** Looked at before SQLite is, which would make an empty or unrelated file into an error of its own. */
internal fun hasSqliteHeader(path: Path): Boolean =
    SystemFileSystem.source(path).buffered().use {
        it.request(SQLITE_HEADER.size.toLong()) && it.readByteArray(SQLITE_HEADER.size).contentEquals(SQLITE_HEADER)
    }

internal fun createParentDirectories(path: Path) {
    path.parent?.let { SystemFileSystem.createDirectories(it) }
}

internal fun deleteLedgerFiles(path: Path) {
    listOf("", "-journal", "-wal", "-shm").forEach {
        SystemFileSystem.delete(Path("$path$it"), mustExist = false)
    }
}
