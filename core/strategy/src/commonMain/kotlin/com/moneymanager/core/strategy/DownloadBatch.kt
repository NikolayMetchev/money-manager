package com.moneymanager.core.strategy

import com.moneymanager.core.engine.DownloadBatch
import com.moneymanager.core.engine.DownloadExchange
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.MatchingWindow
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

fun Connection.read(
    download: Download,
    producedAt: Instant,
    earlier: Map<String, List<JsonElement>> = emptyMap(),
): DownloadBatch {
    val output = strategy.readDownload(download.exchanges, earlier)
    val requests = strategy.requests.associateBy { it.name }
    val items =
        buildMap {
            download.exchanges.forEachIndexed { response, exchange ->
                if (exchange.keep) {
                    val json = Json.parseToJsonElement(exchange.body)
                    itemsOf(json, requests.getValue(exchange.request).items, response).forEachIndexed { row, item ->
                        put(SourceRow(response, row), Place.JsonPath(response, item.path))
                    }
                }
            }
        }
    val key = "download:" + CryptographyRandom.nextBytes(16).toHexString()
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
            (download.exchanges + download.failedRequests).map { exchange ->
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
