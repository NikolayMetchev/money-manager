package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey

/** What a scan observed at a place, with the previous version and source it must still replace. */
data class FolderLink(
    val folder: Long,
    val fileKey: String,
    val path: String,
    val version: String,
    val source: SourceKey,
    val previousVersion: String?,
    val previousSource: Long?,
)

/** Saves a scan's places first. Only then are sources without any remaining place eligible for removal. */
internal suspend fun MoneyManagerDatabase.applyFolderLinks(
    links: List<FolderLink>,
    kept: Set<SourceKey>,
    time: ChangeStamp,
) {
    if (links.isEmpty()) return
    require(links.distinctBy { it.folder to it.fileKey }.size == links.size) { "A folder file was listed twice" }
    val folders = importFoldersQueries
    val replaced = mutableSetOf<Long>()
    val linked = mutableSetOf<Long>()
    for (link in links) {
        val old = folders.folderFile(link.folder, link.fileKey).awaitAsOneOrNull()
        val previous = old?.let { folders.folderFileSource(it.id).awaitAsOneOrNull() }
        require(old?.version == link.previousVersion && previous == link.previousSource) { "The folder changed after it was scanned" }
        val source = requireNotNull(filesQueries.fileByChecksum(link.source.value).awaitAsOneOrNull()) { "The file has not been read" }
        if (previous != null && previous != source) replaced += previous
        folders.rememberFolderFile(link.folder, link.fileKey, link.path, link.version)
        folders.forgetNotAdded(link.folder, link.fileKey)
        val file = folders.folderFile(link.folder, link.fileKey).awaitAsOne()
        folders.linkFolderFile(file.id, source)
        linked += source
    }
    for (source in linked + replaced) {
        val places = folders.placesForSource(source).awaitAsList()
        val names = places.map { it.path.substringAfterLast('/') }.distinct()
        names.singleOrNull()?.let { filesQueries.renameStoredFile(it, source) }
        if (source in replaced && places.isEmpty()) {
            val key = SourceKey(filesQueries.sourceChecksum(source).awaitAsOne())
            if (key !in kept && !sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()) {
                changeFileSource(key, SourceChange.REMOVE, time)
            }
        }
    }
    ledgerQueries.renewMark()
}
