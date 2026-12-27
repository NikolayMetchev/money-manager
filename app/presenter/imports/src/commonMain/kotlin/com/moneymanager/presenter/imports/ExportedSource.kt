package com.moneymanager.presenter.imports

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.csvimporter.DownloadFile
import com.moneymanager.csvimporter.downloadFile
import com.moneymanager.database.sql.MoneyManagerDatabase

/** A source as a file: a file's bytes as they came, or a download's requests and responses. */
class ExportedSource(
    val name: String,
    val bytes: ByteArray,
)

/** What of a file name no system takes. */
private val NOT_IN_A_NAME = Regex("""[/\\:*?"<>|]""")

/** The sources of [sources] that can be saved as files, in that order. What was typed is no file. */
internal suspend fun MoneyManagerDatabase.exportedSources(sources: List<Long>): List<ExportedSource> =
    sources.mapNotNull { id ->
        val file = filesQueries.originalFile(id).awaitAsOneOrNull()
        if (file != null) {
            val name = queriesQueries.sourceList(Long.MAX_VALUE, id, 1).awaitAsOneOrNull()?.name ?: return@mapNotNull null
            ExportedSource(name.replace(NOT_IN_A_NAME, "-"), file)
        } else {
            val download = downloadFile(id) ?: return@mapNotNull null
            val name = "${download.connection} ${download.producedAt.take(DATE_AND_TIME).replace('T', ' ')}.download.json"
            ExportedSource(name.replace(NOT_IN_A_NAME, "-"), DownloadFile.write(download).encodeToByteArray())
        }
    }

private const val DATE_AND_TIME = "2026-01-01T00:00".length
