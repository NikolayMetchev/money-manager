package com.moneymanager.apiimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

/** The responses that the download [source] kept, as [readDownload] reads them. The provider isn't asked. */
suspend fun LedgerDatabase.keptResponses(source: Long): List<Exchange> =
    read.downloadsQueries.storedDownloadRequests(source).awaitAsList().mapNotNull { row ->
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

/** A download as a file: its requests and their responses, which holds no secret. It can be added elsewhere. */
object DownloadFile {
    private const val FORMAT = "money-manager download"

    @Serializable
    data class Content(
        @SerialName("format") val type: String = FORMAT,
        /** The strategy that reads it. */
        val strategy: String,
        /** The connection that it was downloaded through. */
        val connection: String,
        /** Tells one download from another, so that the same file added twice is one download. */
        val key: String,
        val producedAt: String,
        /** Up to when each kind of question was answered, so that the next download goes on from there. */
        val coverage: Map<String, String> = emptyMap(),
        /** What went wrong. */
        val errors: List<String> = emptyList(),
        /** Every request, in order. */
        val requests: List<Answered>,
    )

    /** A request with its answer. It has no [body] if the answer wasn't kept, as that of a login never is. */
    @Serializable
    data class Answered(
        val request: String,
        val method: String,
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val requestedAt: String,
        val respondedAt: String,
        val scopes: Map<String, JsonElement> = emptyMap(),
        val body: String? = null,
    )

    private val json =
        Json {
            prettyPrint = true
            // What the file is has its default, and must be written all the same.
            encodeDefaults = true
        }

    private val tolerant = Json { ignoreUnknownKeys = true }

    fun write(content: Content): String = json.encodeToString(Content.serializer(), content)

    /** Null if [text] isn't a download file. */
    fun read(text: String): Content? =
        // Another JSON file has no such words, and needn't be decoded to tell.
        if (FORMAT !in text) {
            null
        } else {
            runCatching { tolerant.decodeFromString(Content.serializer(), text) }.getOrNull()?.takeIf { it.type == FORMAT }
        }

    /** The requests as a download has them, to be read by the strategy. */
    fun exchanges(content: Content): List<Exchange> =
        content.requests.map {
            Exchange(
                it.request,
                it.method,
                it.url,
                it.headers,
                Instant.parse(it.requestedAt),
                it.body.orEmpty(),
                Instant.parse(it.respondedAt),
                it.scopes,
                keep = it.body != null,
            )
        }
}

/** The download [source] as a file. Null if it is no download, or says nothing of its connection. */
suspend fun LedgerDatabase.downloadFile(source: Long): DownloadFile.Content? =
    transactionWithResult {
        val download = read.downloadsQueries.downloadOfSource(source).awaitAsOneOrNull() ?: return@transactionWithResult null
        val connection = connections(removed = true).firstOrNull { it.id == download.connection_id } ?: return@transactionWithResult null
        val key = read.downloadsQueries.downloadKey(source).awaitAsOneOrNull() ?: return@transactionWithResult null
        val requests =
            read.downloadsQueries.storedDownloadRequests(source).awaitAsList().map { row ->
                DownloadFile.Answered(
                    row.request_name,
                    row.method,
                    row.url,
                    read.downloadsQueries
                        .requestHeaders(row.id)
                        .awaitAsList()
                        .associate { it.name to it.header_value },
                    Instant.fromEpochMilliseconds(row.requested_at).toString(),
                    Instant.fromEpochMilliseconds(row.responded_at ?: row.requested_at).toString(),
                    Json.parseToJsonElement(row.scopes).jsonObject,
                    row.json,
                )
            }
        DownloadFile.Content(
            strategy = connection.strategy.name,
            connection = connection.name,
            key = key,
            producedAt = download.produced_at,
            coverage =
                read.downloadsQueries
                    .downloadCoverage(source)
                    .awaitAsList()
                    .associate { it.endpoint_key to Instant.fromEpochMilliseconds(it.covers_until).toString() },
            errors = read.downloadsQueries.downloadErrors(source).awaitAsList(),
            requests = requests,
        )
    }
