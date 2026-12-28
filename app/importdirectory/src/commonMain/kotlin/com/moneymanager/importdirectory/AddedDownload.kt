package com.moneymanager.importdirectory

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.apiimporter.Download
import com.moneymanager.apiimporter.DownloadFile
import com.moneymanager.apiimporter.connections
import com.moneymanager.apiimporter.itemsByRequest
import com.moneymanager.apiimporter.keptResponses
import com.moneymanager.apiimporter.read
import com.moneymanager.csvimporter.FolderScan
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importer.keep
import com.moneymanager.importer.registerConnection
import kotlin.time.Instant

/**
 * A download that was saved as a file, added as a download: it is read by the strategy that it names, for the connection
 * that it names, which is made if there is none. No provider is asked, and it holds no secret.
 */
internal suspend fun ImportRun.addingDownload(
    file: DownloadFile.Content,
    time: Instant,
): Adding {
    val strategy =
        requireNotNull(
            database.read.strategiesQueries
                .strategyByName(file.strategy)
                .awaitAsOneOrNull(),
        ) {
            "It was downloaded with ${file.strategy}, which isn't here. Get it in Set-up."
        }
    database.registerConnection(file.connection, strategy.id)
    val connection = database.connections().single { it.name.equals(file.connection.trim(), ignoreCase = true) }
    requireNotNull(connection.strategy.api) { "${connection.strategy.name} no longer downloads" }
    val exchanges = DownloadFile.exchanges(file)
    val coverage = file.coverage.mapValues { Instant.parse(it.value) }
    val earlier =
        database.read.strategiesQueries
            .downloadsForConnection(connection.id)
            .awaitAsList()
            .flatMap { database.keptResponses(it) }
    val batch =
        connection
            .read(
                Download(exchanges, coverage, emptyList()),
                Instant.parse(file.producedAt),
                connection.strategy.itemsByRequest(earlier),
                file.key,
            ).copy(errors = file.errors)
    database.keep(downloads = listOf(batch))
    val source = batch.batch.source
    return Adding(
        FolderScan.of(database, ChangeStamp(time, device), downloads = listOf(batch)),
        mapOf(source to Origin(connection.strategy.name, connection.name)),
        downloads = listOf(PreparedConnection(connection.name, connection.strategy.name, source, file.errors)),
    )
}
