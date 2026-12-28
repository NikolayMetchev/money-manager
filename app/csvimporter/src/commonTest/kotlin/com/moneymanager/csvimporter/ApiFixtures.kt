package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Downloader
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.apiimporter.percentDecode
import com.moneymanager.domain.model.rules.Strategy
import kotlin.time.Instant

/** An API strategy with [api] and [requests], as JSON. */
internal fun apiStrategy(
    requests: String,
    api: String = """{ "url": "https://api.example" }""",
): Strategy = StrategyJson.read("""{ "name": "Test API", "api": $api, "requests": $requests }""")

/** A rule for a request whose items aren't read, only fetched. */
internal const val FETCH_ONLY = """[{ "then": { "skip": "only fetched" } }]"""

/** A server that answers with [answer], given each call and how many came before it. */
internal class FakeServer(
    private val answer: (HttpCall, Int) -> HttpReply,
) : HttpTransport {
    val calls = mutableListOf<HttpCall>()

    override suspend fun send(call: HttpCall): HttpReply {
        val before = calls.size
        calls += call
        return answer(call, before)
    }
}

internal fun ok(body: String) = HttpReply(200, body)

/** A call's query, decoded, in the order it was sent. */
internal fun HttpCall.query(): List<Pair<String, String>> =
    url
        .substringAfter('?', "")
        .split('&')
        .filter { it.isNotEmpty() }
        .map { percentDecode(it.substringBefore('=')) to percentDecode(it.substringAfter('=', "")) }

internal fun HttpCall.parameter(name: String): String? = query().firstOrNull { it.first == name }?.second

internal fun downloader(
    strategy: Strategy,
    server: FakeServer,
    now: Instant,
    secrets: Map<String, String> = emptyMap(),
    waits: MutableList<Long> = mutableListOf(),
) = Downloader(strategy, secrets, strategy.secretServers(), server, clock = { now }, sleep = { waits += it })
