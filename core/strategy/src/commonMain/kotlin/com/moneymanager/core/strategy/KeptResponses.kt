package com.moneymanager.core.strategy

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

/** The responses that the download [source] kept, as [readDownload] reads them. The provider isn't asked. */
suspend fun MoneyManagerDatabase.keptResponses(source: Long): List<Exchange> =
    downloadsQueries.storedDownloadRequests(source).awaitAsList().mapNotNull { row ->
        val body = row.json ?: return@mapNotNull null
        Exchange(
            row.request_name,
            row.method,
            row.url,
            emptyMap(),
            Instant.fromEpochMilliseconds(row.requested_at),
            body,
            Instant.fromEpochMilliseconds(checkNotNull(row.responded_at)),
            Json.parseToJsonElement(row.scopes).jsonObject,
        )
    }

/** A download as a file: its requests and their responses, which holds no secret. */
object DownloadFile {
    @Serializable
    private data class Content(
        val requests: List<Answered>,
    )

    @Serializable
    private data class Answered(
        val request: String,
        val method: String = "GET",
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val requestedAt: String,
        val respondedAt: String,
        val scopes: Map<String, JsonElement> = emptyMap(),
        val body: String,
    )

    private val json = Json { prettyPrint = true }

    fun write(exchanges: List<Exchange>): String =
        json.encodeToString(
            Content(
                exchanges.map {
                    Answered(it.request, it.method, it.url, it.headers, "${it.requestedAt}", "${it.respondedAt}", it.scopes, it.body)
                },
            ),
        )

    /** Throws [IllegalArgumentException] if [text] isn't a download file. */
    fun read(text: String): List<Exchange> =
        json.decodeFromString<Content>(text).requests.map {
            Exchange(
                it.request,
                it.method,
                it.url,
                it.headers,
                Instant.parse(it.requestedAt),
                it.body,
                Instant.parse(it.respondedAt),
                it.scopes,
            )
        }
}
