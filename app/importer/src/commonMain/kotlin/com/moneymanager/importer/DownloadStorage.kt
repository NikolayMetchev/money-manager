package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.preserveTransactionVersion
import com.moneymanager.domain.model.Place
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.recognise
import kotlinx.serialization.json.Json

private val publicHeaders =
    setOf(
        "accept",
        "accept-encoding",
        "accept-language",
        "cache-control",
        "content-type",
        "date",
        "if-modified-since",
        "user-agent",
    )

/** Stores what arrived: the requests, their responses and what went wrong. Nothing is made of it yet. */
internal suspend fun LedgerDatabase.storeDownloadContent(download: DownloadBatch): Long {
    val reads = read.ledgerQueries
    val writes = write.ledgerQueries
    writes.insertSource(download.batch.producedAt.toString())
    val source = reads.lastId().awaitAsOne()
    write.downloadsQueries.insertDownload(source)
    write.downloadsQueries.saveDownloadKey(source, download.batch.source.value)
    write.strategiesQueries.linkDownloadConnection(source, download.connection)
    for (exchange in download.exchanges) {
        write.downloadsQueries.insertRequest(source, exchange.requestedAt.toEpochMilliseconds(), exchange.method, exchange.url)
        val request = reads.lastId().awaitAsOne()
        write.downloadsQueries.saveRequestReading(request, exchange.name, exchange.scopes.toString())
        for ([name, value] in exchange.headers) {
            if (name.lowercase() in publicHeaders) write.downloadsQueries.insertPublicRequestHeader(request, name, value)
        }
        exchange.json?.let { json ->
            require(runCatching { Json.parseToJsonElement(json) }.isSuccess) { "Invalid response JSON" }
            write.downloadsQueries.insertResponse(request, exchange.respondedAt.toEpochMilliseconds(), json)
        }
    }
    for ([key, coveredUntil] in download.coverage) {
        write.downloadsQueries.saveCoverage(source, key, coveredUntil.toEpochMilliseconds())
    }
    download.errors.filter { it.isNotBlank() }.forEachIndexed { position, message ->
        write.downloadsQueries.insertDownloadError(source, position.toLong(), message)
    }
    return source
}

/** What a read of downloads alters, which the change that reads them works out afterwards. */
internal class Altered(
    val existing: Map<Set<Long>, Long>,
    val transactions: MutableSet<Long>,
    val entityRecords: MutableList<Long>,
)

/**
 * Reads a download, stored or not. One that was read before has its records replaced, so what a person decided stays on
 * them.
 */
internal suspend fun LedgerDatabase.storeDownload(
    change: Long,
    download: DownloadBatch,
    identity: String,
    altered: Altered,
) {
    val batch = download.batch
    val strategy = requireNotNull(read.strategiesQueries.strategyByName(batch.reading.strategy).awaitAsOneOrNull())
    require(read.strategiesQueries.connectionStrategy(download.connection).awaitAsOneOrNull() == strategy.id) {
        "The download belongs to a different strategy"
    }
    val stored = read.downloadsQueries.downloadByKey(batch.source.value).awaitAsOneOrNull()
    val source = stored ?: storeDownloadContent(download)
    val requests = read.downloadsQueries.requestIds(source).awaitAsList()
    require(requests.size == download.exchanges.size) { "Download identifies different content" }
    val responses =
        download.exchanges.indices
            .filter { download.exchanges[it].json != null }
            .associateWith { requests[it] }
    val wasRead = read.downloadsQueries.downloadReading(source).awaitAsOneOrNull() != null
    val removed = read.sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()
    var records = recognise(batch)
    if (wasRead) {
        val previous = storedRecords(source, batch.source)
        val previousIds = previous.map { it.id }.toSet()
        for ([ids, transaction] in altered.existing) {
            if (ids.any { it in previousIds }) {
                preserveTransactionVersion(transaction, change)
                altered.transactions.add(transaction)
            }
        }
        records = prepareReplacement(previous, records.placedAt(download), true, change)
        write.downloadsQueries.clearSourceJsonPaths(source)
        write.downloadsQueries.clearItemErrors(source)
        write.entitiesQueries.clearSourceInstitution(source)
        altered.entityRecords.addAll(read.entitiesQueries.sourceEntityRecords(source).awaitAsList())
        write.ordersQueries.clearSourceOrders(source)
    }
    write.sourceLifecycleQueries.restoreSource(source)
    val action =
        when {
            removed -> SourceAction.RESTORED
            wasRead -> SourceAction.READ_AGAIN
            else -> SourceAction.ADDED
        }
    linkChange(change, source, action)
    write.downloadsQueries.saveDownloadReading(source, identity)
    write.strategiesQueries.recordReading(change, source, strategy.id)
    write.entitiesQueries.setSourceStrategy(source, batch.reading.strategy)
    batch.reading.institution?.let { institution ->
        write.entitiesQueries.setSourceInstitution(source, institution)
        write.strategiesQueries.recordReadingInstitution(change, source, institution)
    }
    batch.matchingWindow?.let { write.strategiesQueries.recordReadingWindow(change, source, it.businessDays.toLong()) }
    for (unread in batch.unread) {
        val item = download.items.getValue(unread.row)
        write.downloadsQueries.recordItemError(responses.getValue(item.response), item.path, unread.reason)
    }
    val writer = ReportedEntityWriter(this, source, responses)
    storeEntities(batch.entities, writer, false)
    for (order in batch.orders) storeOrder(source, order, writer, responses)
    for (record in records) storeRecord(source, record, writer, batch.reading.holder, null, responses, download.items)
}

/** With where each line is, as it is stored, so that a new reading can be paired with the last. */
private fun List<Record>.placedAt(download: DownloadBatch): List<Record> =
    map { record ->
        record.copy(
            lines = record.lines.map { it.copy(jsonPaths = it.places(download.items)) },
            stated = record.stated.map { it.copy(jsonPaths = it.places(download.items)) },
        )
    }

fun Line.places(items: Map<com.moneymanager.domain.model.SourceRow, Place.JsonPath>): List<Place.JsonPath> =
    (jsonPaths + rows.mapNotNull(items::get)).distinct()

/** Where each line of the download [source] is, with its response numbered by its place among the requests. */
internal suspend fun LedgerDatabase.storedJsonPaths(source: Long): Map<Long, List<Place.JsonPath>> {
    val requests =
        read.downloadsQueries
            .requestIds(source)
            .awaitAsList()
            .withIndex()
            .associate { it.value to it.index }
    return read.downloadsQueries
        .jsonPathsForSource(source)
        .awaitAsList()
        .groupBy({ it.line_id }, { Place.JsonPath(requests.getValue(it.request_id), it.path) })
}
