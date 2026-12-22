package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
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

internal suspend fun MoneyManagerDatabase.storeDownload(
    change: Long,
    download: DownloadBatch,
) {
    val batch = download.batch
    val strategy = requireNotNull(strategiesQueries.strategyByName(batch.reading.strategy).awaitAsOneOrNull())
    require(strategiesQueries.connectionStrategy(download.connection).awaitAsOneOrNull() == strategy.id) {
        "The download belongs to a different strategy"
    }
    val queries = ledgerQueries
    queries.insertSource(batch.producedAt.toString())
    val source = queries.lastId().awaitAsOne()
    downloadsQueries.insertDownload(source)
    downloadsQueries.saveDownloadKey(source, batch.source.value)
    strategiesQueries.linkDownloadConnection(source, download.connection)
    linkChange(change, source, SourceAction.ADDED)
    strategiesQueries.recordReading(change, source, strategy.id)
    entitiesQueries.setSourceStrategy(source, batch.reading.strategy)
    batch.reading.institution?.let { institution ->
        entitiesQueries.setSourceInstitution(source, institution)
        strategiesQueries.recordReadingInstitution(change, source, institution)
    }
    batch.matchingWindow?.let { strategiesQueries.recordReadingWindow(change, source, it.businessDays.toLong()) }

    val responses = mutableMapOf<Int, Long>()
    for ([index, exchange] in download.exchanges.withIndex()) {
        downloadsQueries.insertRequest(source, exchange.requestedAt.toEpochMilliseconds(), exchange.method, exchange.url)
        val request = queries.lastId().awaitAsOne()
        downloadsQueries.saveRequestReading(request, exchange.name, exchange.scopes.toString())
        for ([name, value] in exchange.headers) {
            if (name.lowercase() in publicHeaders) downloadsQueries.insertPublicRequestHeader(request, name, value)
        }
        exchange.json?.let { json ->
            require(runCatching { Json.parseToJsonElement(json) }.isSuccess) { "Invalid response JSON" }
            downloadsQueries.insertResponse(request, exchange.respondedAt.toEpochMilliseconds(), json)
            responses[index] = request
        }
    }
    for ([key, coveredUntil] in download.coverage) {
        downloadsQueries.saveCoverage(source, key, coveredUntil.toEpochMilliseconds())
    }
    for (unread in batch.unread) {
        val item = download.items.getValue(unread.row)
        downloadsQueries.recordItemError(responses.getValue(item.response), item.path, unread.reason)
    }
    val writer = ReportedEntityWriter(this, source, responses)
    storeEntities(batch.entities, writer, false)
    for (order in batch.orders) storeOrder(source, order, writer, responses)
    for (record in recognise(batch)) storeRecord(source, record, writer, batch.reading.holder, null, responses, download.items)
}
