package com.moneymanager.apiimporter

import com.moneymanager.csvimporter.itemsOf
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.MatchingWindow
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.importengineapi.DownloadExchange
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

private const val KEY_BYTES = 16

fun Connection.read(
    download: Download,
    producedAt: Instant,
    earlier: Map<String, List<JsonElement>> = emptyMap(),
    key: String = "download:" + CryptographyRandom.nextBytes(KEY_BYTES).toHexString(),
): DownloadBatch {
    // Times are stored in milliseconds, and reading the stored responses again must give the same.
    val exchanges = download.exchanges.map { it.asStored() }
    val output = strategy.readDownload(exchanges, earlier)
    val requests = strategy.requests.associateBy { it.name }
    val items =
        buildMap {
            exchanges.forEachIndexed { response, exchange ->
                if (exchange.keep) {
                    val json = Json.parseToJsonElement(exchange.body)
                    itemsOf(json, requests.getValue(exchange.request).items, response).forEachIndexed { row, item ->
                        put(SourceRow(response, row), Place.JsonPath(response, item.path))
                    }
                }
            }
        }
    return DownloadBatch(
        connection = id,
        batch =
            ImportBatch(
                source = SourceKey(key),
                producedAt = producedAt,
                reading = Reading(strategy.name, institution = strategy.institution),
                matchingWindow = strategy.settings.matchingWindow?.let(::MatchingWindow),
                records = output.records,
                entities = output.entities,
                orders = output.orders,
                unread = output.unread.filter { it.row in items },
            ),
        skipped = output.skipped.filterKeys { it in items },
        exchanges =
            (exchanges + download.failedRequests.map { it.asStored() }).map { exchange ->
                DownloadExchange(
                    exchange.request,
                    exchange.method,
                    exchange.url,
                    exchange.headers,
                    exchange.requestedAt,
                    exchange.respondedAt,
                    exchange.body.takeIf { exchange.keep },
                    JsonObject(exchange.scopes),
                )
            },
        coverage = download.coverage,
        items = items,
    )
}

private fun Exchange.asStored(): Exchange =
    Exchange(request, method, url, headers, requestedAt.toMillis(), body, respondedAt.toMillis(), scopes, keep)

// The fraction of a second that is kept.
private fun Instant.toMillis(): Instant = Instant.fromEpochMilliseconds(toEpochMilliseconds())
