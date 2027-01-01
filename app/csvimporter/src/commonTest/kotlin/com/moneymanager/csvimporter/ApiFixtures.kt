package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Downloader
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.apiimporter.percentDecode
import com.moneymanager.domain.model.rules.Strategy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlin.time.Duration.Companion.milliseconds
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

/**
 * Downloads from [server] in the test's own time, which moves on as the downloader sleeps. Every answer takes [latency], so
 * that requests are on their way side by side.
 */
@OptIn(ExperimentalCoroutinesApi::class) // The test scheduler's time.
internal class TimedDownloader(
    scope: TestScope,
    strategy: Strategy,
    server: FakeServer,
    start: Instant,
    secrets: Map<String, String> = emptyMap(),
    latency: Long = 10,
) {
    /** Each request's path and query with when it was sent, in milliseconds from the start. */
    val sent = mutableListOf<Pair<String, Long>>()

    /** The most requests that were on their way at once. */
    var most = 0
        private set
    private var now = 0

    val downloader =
        Downloader(
            strategy,
            secrets,
            strategy.secretServers(),
            { call ->
                sent += call.url.substringAfter(".example/") to scope.testScheduler.currentTime
                most = maxOf(most, ++now)
                delay(latency.milliseconds)
                now--
                server.send(call)
            },
            clock = { start + scope.testScheduler.currentTime.milliseconds },
            sleep = { delay(it.milliseconds) },
        )
}
