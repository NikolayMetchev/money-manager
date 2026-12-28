package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.FolderLink
import com.moneymanager.importengineapi.SourceChange

/** Saves a scan's places first. Only then are sources without any remaining place eligible for removal. */
internal suspend fun LedgerDatabase.applyFolderLinks(
    links: List<FolderLink>,
    kept: Set<SourceKey>,
    time: ChangeStamp,
) {
    if (links.isEmpty()) return
    require(links.distinctBy { it.folder to it.fileKey }.size == links.size) { "A folder file was listed twice" }
    val foldersReads = read.importFoldersQueries
    val foldersWrites = write.importFoldersQueries
    val replaced = mutableSetOf<Long>()
    val linked = mutableSetOf<Long>()
    for (link in links) {
        val old = foldersReads.folderFile(link.folder, link.fileKey).awaitAsOneOrNull()
        val previous = old?.let { foldersReads.folderFileSource(it.id).awaitAsOneOrNull() }
        require(old?.version == link.previousVersion && previous == link.previousSource) { "The folder changed after it was scanned" }
        val source = requireNotNull(read.filesQueries.fileByChecksum(link.source.value).awaitAsOneOrNull()) { "The file has not been read" }
        if (previous != null && previous != source) replaced += previous
        foldersWrites.rememberFolderFile(link.folder, link.fileKey, link.path, link.version)
        foldersWrites.forgetNotAdded(link.folder, link.fileKey)
        val file = foldersReads.folderFile(link.folder, link.fileKey).awaitAsOne()
        foldersWrites.linkFolderFile(file.id, source)
        linked += source
    }
    for (source in linked + replaced) {
        val places = foldersReads.placesForSource(source).awaitAsList()
        val names = places.map { it.path.substringAfterLast('/') }.distinct()
        names.singleOrNull()?.let { write.filesQueries.renameStoredFile(it, source) }
        if (source in replaced && places.isEmpty()) {
            val key = SourceKey(read.filesQueries.sourceChecksum(source).awaitAsOne())
            if (key !in kept && !read.sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()) {
                changeFileSource(key, SourceChange.REMOVE, time)
            }
        }
    }
    write.ledgerQueries.renewMark()
}
