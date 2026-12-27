package com.moneymanager.apiimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.csvimporter.itemsOf
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.SourceRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

/** One item of a response: what a rule of the strategy is run on. */
class DownloadedItem(
    /** The name of the request that it was answered to. */
    val request: String,
    val requestId: Long,
    /** Where it is in the response. */
    val path: String,
    val json: JsonElement,
    /** The reason of the rule that leaves it out, if one does. */
    val leftOut: String?,
)

/**
 * The items of the download [source], in the order that they came, as the strategy of its connection reads them now. None
 * if the connection or its strategy is gone, or if no response was kept.
 */
suspend fun MoneyManagerDatabase.downloadedItems(source: Long): List<DownloadedItem> =
    transactionWithResult {
        val download = downloadsQueries.downloadOfSource(source).awaitAsOneOrNull() ?: return@transactionWithResult emptyList()
        val connection =
            connections(removed = true).firstOrNull { it.id == download.connection_id }
                ?: return@transactionWithResult emptyList()
        val rows = downloadsQueries.storedDownloadRequests(source).awaitAsList()
        val exchanges =
            rows.map { row ->
                Exchange(
                    row.request_name,
                    row.method,
                    row.url,
                    emptyMap(),
                    Instant.fromEpochMilliseconds(row.requested_at),
                    row.json.orEmpty(),
                    Instant.fromEpochMilliseconds(row.responded_at ?: row.requested_at),
                    Json.parseToJsonElement(row.scopes).jsonObject,
                    keep = row.json != null,
                )
            }
        val earlier =
            strategiesQueries
                .downloadsForConnection(connection.id)
                .awaitAsList()
                .filter { it < source }
                .flatMap { keptResponses(it) }
        val strategy = connection.strategy
        val skipped = strategy.readDownload(exchanges, strategy.itemsByRequest(earlier)).skipped
        // A request without rules only says what to ask next.
        val requests = strategy.requests.filter { it.rules.isNotEmpty() }.associateBy { it.name }
        rows.indices.flatMap { index ->
            val request = requests[rows[index].request_name] ?: return@flatMap emptyList()
            val json = rows[index].json?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            val items = json?.let { itemsOf(it, request.items, index) }.orEmpty()
            items.mapIndexed { at, item ->
                DownloadedItem(request.name, rows[index].id, item.path, item.element, skipped[SourceRow(index, at)])
            }
        }
    }
