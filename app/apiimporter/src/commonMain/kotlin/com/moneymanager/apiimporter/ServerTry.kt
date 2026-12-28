package com.moneymanager.apiimporter

import com.moneymanager.csvimporter.itemsOf
import com.moneymanager.csvimporter.secretServers
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Strategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock
import kotlin.time.Instant

/** What a [Downloader] notes while it only tries a server. */
internal class Trial {
    var request: String? = null

    /** For a request the server refused, which of its `ok` didn't hold. */
    val failed = mutableMapOf<String, List<Condition>>()
}

/** One call to the server as it was sent, and its answer. Where a secret was, its name is, never its value. */
data class TriedCall(
    /** The request of the strategy it was for. A token's exchange and the server's clock belong to the one that needed them. */
    val request: String,
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String?,
    /** What was signed for it, if it was. A hashed part is shown as `sha256(…)`. */
    val signed: String?,
    /** Null if no answer came. */
    val status: Int?,
    val answer: String,
)

/** What a try of a provider's server did. Nothing is stored, and no record is made. */
data class ServerTry(
    /** In the order they were sent. */
    val calls: List<TriedCall>,
    /** The items of each request's answer. */
    val items: Map<String, List<JsonElement>>,
    /** Each request that didn't work, with which of its `ok` didn't hold. */
    val failed: Map<String, List<Condition>>,
    val errors: List<String>,
    /** What was answered, with each secret's name in place of its value: a sample to try the rules on. */
    val exchanges: List<Exchange>,
)

/**
 * Sends one page of each request of [strategy]: for the first item where it is asked once for each, and for the newest window.
 * [secrets] may be typed for this try alone, and are sent only to [servers], which the person was told before.
 */
suspend fun tryServer(
    strategy: Strategy,
    secrets: Map<String, String>,
    servers: Set<String> = strategy.secretServers(),
    http: HttpTransport = PlatformTransport(),
    clock: () -> Instant = { Clock.System.now() },
): ServerTry {
    val trial = Trial()
    val sent = mutableListOf<Sending>()
    lateinit var downloader: Downloader
    val watched =
        HttpTransport { call ->
            val sending = Sending(trial.request.orEmpty(), call, downloader.signer.signedText)
            sent += sending
            http.send(call).also { sending.reply = it }
        }
    downloader = Downloader(strategy, secrets, servers, watched, clock).also { it.trial = trial }
    val download = downloader.download()
    // After everything is sent, so that a token the server gave late is taken out of what came before it too.
    val hidden = Concealment(downloader.signer.concealed, secrets)
    val items =
        download.exchanges.groupBy { it.request }.mapValues { [name, exchanges] ->
            val path = strategy.requests.first { it.name == name }.items
            exchanges.flatMap { exchange ->
                runCatching { Json.parseToJsonElement(hidden.of(exchange.body)) }
                    .getOrNull()
                    ?.let { json -> itemsOf(json, path, null).map { it.element } }
                    .orEmpty()
            }
        }
    return ServerTry(
        calls =
            sent.map { each ->
                TriedCall(
                    each.request,
                    each.call.method,
                    hidden.of(each.call.url),
                    each.call.headers.mapValues { hidden.of(it.value) },
                    each.call.body?.let(hidden::of),
                    each.signed?.let(hidden::of),
                    each.reply?.status,
                    each.reply
                        ?.body
                        ?.let(hidden::of)
                        .orEmpty(),
                )
            },
        items = items,
        failed = trial.failed,
        errors = download.errors.map(hidden::of),
        exchanges =
            download.exchanges.map {
                Exchange(
                    it.request,
                    it.method,
                    hidden.of(it.url),
                    it.headers,
                    it.requestedAt,
                    hidden.of(it.body),
                    it.respondedAt,
                    it.scopes,
                    it.keep,
                )
            },
    )
}

/** [tryServer] with the secrets of [connection], for [draft] of its strategy. */
suspend fun Connections.tryServer(
    connection: Connection,
    draft: Strategy = connection.strategy,
    http: HttpTransport = PlatformTransport(),
): ServerTry {
    val [secrets, servers] = secretsFor(connection, draft)
    return tryServer(draft, secrets, servers, http)
}

private class Sending(
    val request: String,
    val call: HttpCall,
    val signed: String?,
) {
    var reply: HttpReply? = null
}

/** Puts each secret's name where its value is, however it was written on the way. */
private class Concealment(
    made: Map<String, String>,
    typed: Map<String, String>,
) {
    // Longest first, so a secret that holds another is taken out whole.
    private val replacements =
        (typed.entries.associate { it.value to it.key } + made)
            .filterKeys { it.isNotBlank() }
            .flatMap { [value, name] ->
                listOf(value, percentEncode(value), JsonPrimitive(value).toString().removeSurrounding("\"")).map { it to "{$name}" }
            }.distinctBy { it.first }
            .sortedByDescending { it.first.length }

    fun of(text: String): String = replacements.fold(text) { result, [value, name] -> result.replace(value, name) }
}
