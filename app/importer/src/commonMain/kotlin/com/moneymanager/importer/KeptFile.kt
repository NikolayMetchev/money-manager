package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.DownloadBatch
import kotlin.time.Instant

/** A file as it arrived, before anything is made of it. */
class KeptFile(
    val source: SourceKey,
    val name: String,
    val original: ByteArray,
    val producedAt: Instant,
)

/**
 * Keeps what arrived, so that it isn't lost if nothing can read it, or if it is read and not added. It is a source that
 * says nothing until a request reads it. What is here already is left as it is. It is a write of its own and no change.
 */
suspend fun LedgerDatabase.keep(
    files: List<KeptFile> = emptyList(),
    downloads: List<DownloadBatch> = emptyList(),
) {
    transaction {
        var kept = false
        for (file in files) {
            if (read.filesQueries.fileByChecksum(file.source.value).awaitAsOneOrNull() != null) continue
            write.ledgerQueries.insertSource(file.producedAt.toString())
            val source = read.ledgerQueries.lastId().awaitAsOne()
            write.ledgerQueries.insertFile(source, file.name, file.source.value)
            write.filesQueries.insertBlob(source, file.original)
            kept = true
        }
        for (download in downloads) {
            if (read.downloadsQueries.downloadByKey(download.batch.source.value).awaitAsOneOrNull() != null) continue
            storeDownloadContent(download)
            kept = true
        }
        if (kept) write.ledgerQueries.renewMark()
    }
}
