package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList

private fun insideFolder(
    path: String,
    parent: String,
): Boolean = parent.isEmpty() || path == parent || path.startsWith("$parent/")

/** A remembered folder account is only a fallback for sources that do not identify their own account. */
suspend fun LedgerDatabase.folderAccountForPath(
    folder: Long,
    path: String,
): Long? =
    this.read.importFoldersQueries
        .folderAccounts(folder)
        .awaitAsList()
        .firstOrNull { insideFolder(path, it.path) }
        ?.account_id

suspend fun LedgerDatabase.isSkippedFolderPath(
    folder: Long,
    path: String,
): Boolean =
    this.read.importFoldersQueries
        .skippedFolderPaths(folder)
        .awaitAsList()
        .any { insideFolder(path, it) }
