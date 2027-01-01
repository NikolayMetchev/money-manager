package com.moneymanager.apiimporter

import co.touchlab.kermit.Logger
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.csvimporter.Compiled
import com.moneymanager.csvimporter.Evaluation
import com.moneymanager.csvimporter.Item
import com.moneymanager.csvimporter.ItemRow
import com.moneymanager.csvimporter.ServerNotAllowedException
import com.moneymanager.csvimporter.itemsOf
import com.moneymanager.csvimporter.serverOf
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window
import com.moneymanager.tasks.Progress
import com.moneymanager.tasks.saying
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** One request and the server's answer, as kept. Its [headers] are those anybody may see: never what proves who asked. */
class Exchange(
    val request: String,
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val requestedAt: Instant,
    val body: String,
    val respondedAt: Instant,
    /** The items of earlier requests it was asked about, by their request's name. */
    val scopes: Map<String, JsonElement> = emptyMap(),
    /** Whether the response is stored, or only read. */
    val keep: Boolean = true,
)

/** What a download fetched. [coverage] says, for each kind of question asked, up to when everything was fetched. */
class Download(
    val exchanges: List<Exchange>,
    val coverage: Map<String, Instant>,
    /** What the server refused, each saying which request. Coverage isn't moved past one. */
    val errors: List<String>,
    /** Requests which did not produce readable items. Their public metadata is kept without the refusal body. */
    val failedRequests: List<Exchange> = emptyList(),
)

private val downloadLogger = Logger.withTag("Downloader")

/**
 * Downloads what [strategy]'s requests ask for, signed with [secrets]. The requests are asked all at once, each waiting only
 * for those whose items it needs, and for the pacing they share. What is returned is in the strategy's order.
 *
 * A request whose [Request.window] or time-ordered paging was fully fetched before starts a week, or [Window.overlap], before that `coverage`
 * (unless `full`); `earlier` is what earlier downloads' requests returned, for the requests that read all of one
 * (`{@deposits[*].coin}`).
 */
class Downloader(
    private val strategy: Strategy,
    secrets: Map<String, String>,
    /** The servers the secrets were given for, as [serverOf] writes them. */
    servers: Set<String>,
    private val http: HttpTransport = PlatformTransport(),
    private val clock: () -> Instant = { Clock.System.now() },
    private val sleep: suspend (Long) -> Unit = { delay(it.milliseconds) },
) {
    /** Set for a try of the server: one item of `for`, the newest window and one page of each request. */
    internal var trial: Trial? = null

    private val api = requireNotNull(strategy.api) { "${strategy.name} isn't an API strategy" }
    internal val signer = Signer(api.auth, secrets, http, api.url.trimEnd('/'), clock, servers)
    private val compiled = Compiled()
    private var lastSent: Instant? = null
    private val lastSentTo = mutableMapOf<String, Instant>()

    /** Taken in turn to send, so that any two requests are [com.moneymanager.domain.model.rules.Pace.every] apart. */
    private val next = Mutex()
    private val paths = mutableMapOf<String, Mutex>()

    /** Nothing is sent before this, after a refusal for asking too often. */
    private var heldUntil: Instant? = null

    // A server refuses a nonce lower than one it has had, so requests carrying one mustn't overtake each other.
    private val usesNonce =
        "@nonce" in
            api.auth.sign
                ?.toString()
                .orEmpty()
    private val oneAtATime = if (usesNonce) Mutex() else null
    private var asked = 0
    private var finished = 0

    // Each request of the strategy is an endpoint to whoever watches.
    private suspend fun showProgress(doing: String? = null) {
        val total = strategy.requests.size
        val left = "${total - finished} of $total endpoints still downloading, $asked requests sent"
        saying(Progress.counted(listOfNotNull(doing, left).joinToString(" · "), finished, total))
    }

    suspend fun download(
        coverage: Map<String, Instant> = emptyMap(),
        earlier: Map<String, List<JsonElement>> = emptyMap(),
        full: Boolean = false,
        /** The answers already added, which [Paging.resume] goes on from. */
        added: List<Exchange> = emptyList(),
    ): Download =
        withContext(oneThread()) {
            val walk = Walk(clock(), if (full) emptyMap() else coverage, earlier, if (full) emptyList() else added)
            walk.all()
            walk.download()
        }

    // One thread at a time, so what the requests share needs no locks while they wait for the server side by side. It is
    // the caller's dispatcher where that can be limited, and so its clock too.
    private suspend fun oneThread(): CoroutineDispatcher {
        val callers = currentCoroutineContext()[ContinuationInterceptor] as? CoroutineDispatcher
        return try {
            callers?.limitedParallelism(1)
        } catch (e: UnsupportedOperationException) {
            downloadLogger.d(e) { "The caller's dispatcher can't be limited to one thread" }
            null
        } ?: ioDispatcher.limitedParallelism(1)
    }

    private inner class Walk(
        val now: Instant,
        val coverage: Map<String, Instant>,
        val earlier: Map<String, List<JsonElement>>,
        added: List<Exchange>,
    ) {
        /** Set when the server asks to be left alone for longer than a request waits: nothing more is sent. */
        var heldOff = false

        /** Each request's items so far, with the scopes they were asked in. */
        val items = mutableMapOf<String, MutableList<Pair<Item, Map<String, JsonElement>>>>()

        private val fetched = strategy.requests.map { Fetched(it) }

        private val added = added.groupBy { it.request }

        /** Asks every request, each as soon as those that it needs the items of are done. A try asks one after another. */
        suspend fun all() =
            coroutineScope {
                showProgress()
                val jobs = mutableMapOf<String, Job>()
                fetched.forEach { each ->
                    val request = each.request
                    val written = Json.encodeToString(Request.serializer(), request.copy(rules = emptyList()))
                    val needed = jobs.filterKeys { name -> name == request.forEach || "@$name[" in written }.values.toList()
                    val job =
                        launch {
                            needed.joinAll()
                            each(each)
                            finished++
                            showProgress()
                        }
                    jobs[request.name] = job
                    if (trial != null) job.join()
                }
            }

        /** Asks one request, of each item that it is for, one after another. */
        private suspend fun each(fetched: Fetched) {
            val request = fetched.request
            val parents =
                request.forEach?.let { name -> items[name].orEmpty().map { [item, scopes] -> scopes + (name to item.element) } }
                    ?: listOf(emptyMap())
            val wanted =
                parents.asSequence().filter { scopes ->
                    val row = row(Item(JsonNull), scopes)
                    request.conditions.all { Evaluation(row, emptyMap(), compiled).holds(it) }
                }
            for (scopes in if (trial == null) wanted else wanted.take(1)) {
                if (heldOff) break
                trial?.request = request.name
                request(fetched, scopes)
            }
        }

        fun download() =
            Download(
                fetched.flatMap { it.exchanges },
                buildMap { fetched.forEach { putAll(it.covered) } },
                fetched.flatMap { it.errors },
                fetched.flatMap { it.failedRequests },
            )

        fun row(
            item: Item,
            scopes: Map<String, JsonElement>,
        ): ItemRow {
            val lists =
                (earlier.keys + items.keys).associateWith { name ->
                    earlier[name].orEmpty().map { element -> Item(element) } + items[name].orEmpty().map { pair -> pair.first }
                }
            return ItemRow(item, scopes = scopes.mapValues { Item(it.value) }, lists = lists)
        }

        private suspend fun request(
            fetched: Fetched,
            scopes: Map<String, JsonElement>,
        ) {
            val request = fetched.request
            val row = row(Item(JsonNull), scopes)
            val evaluation = Evaluation(row, emptyMap(), compiled)
            val path = evaluation.text(Value.Text(request.path))?.value ?: request.path
            val query = request.query.mapNotNull { [name, value] -> evaluation.text(value)?.let { name to it.value } }
            val form = request.form.mapNotNull { [name, value] -> evaluation.text(value)?.let { name to it.value } }
            val key = coverageKey(request.method, path, query)
            val closed = request.closed.isNotEmpty() && request.closed.all { evaluation.holds(it) }
            if (closed && askedWhileClosed(key)) return
            val done = ask(fetched, scopes, key, path, query, form)
            // Kept apart, so that one that opens and closes again is asked once more.
            if (done && request.closed.isNotEmpty() && trial == null) {
                fetched.covered[if (closed) closedKey(key) else openKey(key)] = now
            }
        }

        private fun askedWhileClosed(key: String): Boolean {
            val closed = coverage[closedKey(key)] ?: return false
            val open = coverage[openKey(key)] ?: return true
            return closed > open
        }

        /** Whether all of it was answered. */
        private suspend fun ask(
            fetched: Fetched,
            scopes: Map<String, JsonElement>,
            key: String,
            path: String,
            query: List<Pair<String, String>>,
            form: List<Pair<String, String>>,
        ): Boolean {
            val request = fetched.request
            val since = coverage[key]
            val window = request.window
            if (window == null) {
                val pages = Pages(fetched, path, query, form, scopes, timeFloor = since?.let { it - OVERLAP })
                val done = pages.walk(null, resumeAfter(request, path, query, scopes)) == WindowEnd.DONE
                if (done && request.paging?.formats?.isNotEmpty() == true) fetched.covered[key] = now
                return done
            }
            var reached: Instant? = null
            var newest: Instant? = null
            var done = true
            val all = windows(window, now, since)
            for (each in if (trial == null) all else all.takeLast(1)) {
                val bounds =
                    listOfNotNull(
                        window.from to windowText(each.from, window.format),
                        window.to?.let { it to windowText(each.to, window.format) },
                    )
                val pages = Pages(fetched, path, query + bounds, form, scopes, timeFloor = null)
                if (pages.walk(window) == WindowEnd.FAILED) {
                    done = false
                    break
                }
                reached = each.to
                newest = listOfNotNull(newest, pages.newest).maxOrNull()
            }
            // Just after the newest item, so that it isn't asked for again. Without one, nothing was reached.
            val covered = if (window.reached == null) reached else newest?.let { it + 1.milliseconds }
            covered?.let { fetched.covered[key] = it }
            return done
        }

        /**
         * The id or time that an added answer to this same question got furthest to: the largest if they are numbers, else
         * the last.
         */
        private fun resumeAfter(
            request: Request,
            path: String,
            query: List<Pair<String, String>>,
            scopes: Map<String, JsonElement>,
        ): String? {
            val paging = request.paging?.takeIf { it.kind == PagingKind.LAST && it.resume } ?: return null
            val paged = setOfNotNull(paging.send, paging.sizeParameter)
            val asked = query.filter { it.first !in paged }.toMap()
            val address = address(path)
            val values =
                added[request.name]
                    .orEmpty()
                    .filter {
                        it.url.substringBefore('?') == address && requestedQuery(it.url).filterKeys { name -> name !in paged } == asked
                    }.mapNotNull { exchange ->
                        val last = itemsOf(Json.parseToJsonElement(exchange.body), request.items, null).lastOrNull()
                        last?.let { lastValue(paging, it, scopes) }
                    }
            return values.filter { it.toLongOrNull() != null }.maxByOrNull { it.toLong() } ?: values.lastOrNull()
        }

        private fun lastValue(
            paging: Paging,
            item: Item,
            scopes: Map<String, JsonElement>,
        ): String? =
            paging.read
                ?.let { read -> Evaluation(row(item, scopes), emptyMap(), compiled).text(Value.Text("{$read}"))?.value }
                ?.takeIf { it.isNotBlank() }

        private fun address(path: String): String = if (path.startsWith("http")) path else api.url.trimEnd('/') + path

        private fun afterValue(
            paging: Paging,
            value: String,
        ): List<Pair<String, String>> {
            val sent = value.toLongOrNull()?.takeIf { paging.add != 0L }?.let { number -> (number + paging.add).toString() } ?: value
            return listOf(paging.send to sent)
        }

        private inner class Pages(
            val fetched: Fetched,
            val path: String,
            val query: List<Pair<String, String>>,
            val form: List<Pair<String, String>>,
            val scopes: Map<String, JsonElement>,
            val timeFloor: Instant?,
        ) {
            private val request = fetched.request

            /** The newest time [Window.reached] reads in these pages' items. */
            var newest: Instant? = null
                private set

            private var previous: String? = null
            private var oldest: Instant? = null
            private var offset = if (request.paging?.pages == true) 1L else 0L

            suspend fun walk(
                window: Window?,
                after: String? = null,
            ): WindowEnd {
                val paging = request.paging
                val size = paging?.sizeParameter?.let { name -> listOf(name to paging.size.toString()) }.orEmpty()
                var asked = paging?.takeIf { p -> p.kind == PagingKind.OFFSET }?.let { p -> listOf(p.send to offset.toString()) }.orEmpty()
                if (paging != null && after != null) {
                    previous = after
                    asked = afterValue(paging, after)
                }
                repeat(MAX_PAGES) {
                    // What a page asks for replaces where the request starts: `fromId=0`, then after the last one.
                    val first = query.filter { [name, _] -> asked.none { it.first == name } }
                    val sent = send(fetched, path, first + size + asked, form) ?: return WindowEnd.FAILED
                    val json = runCatching { Json.parseToJsonElement(sent.reply.body) }.getOrNull()
                    val whole = row(Item(json ?: JsonNull), scopes)
                    if (json == null || sent.reply.status !in OK || !request.ok.all { condition -> holds(whole, condition) }) {
                        return refused(sent, json, whole, window)
                    }
                    val found = itemsOf(json, request.items, null)
                    fetched.exchanges += sent.exchange(scopes)
                    items.getOrPut(request.name) { mutableListOf() } += found.map { item -> item to scopes }
                    window?.reached?.let { time -> newest = listOfNotNull(newest, newestOf(time, found)).maxOrNull() }
                    if (trial != null) return WindowEnd.DONE
                    asked = paging?.let { p -> next(p, whole, found) } ?: return WindowEnd.DONE
                }
                fetched.errors += "${request.name}: more than $MAX_PAGES pages"
                return WindowEnd.FAILED
            }

            private fun newestOf(
                time: Value,
                found: List<Item>,
            ): Instant? =
                found
                    .mapNotNull { item ->
                        when (val read = Evaluation(row(item, scopes), emptyMap(), compiled).time(time)?.value) {
                            is EventTime.Exact -> read.instant
                            is EventTime.DateOnly -> read.date.atStartOfDayIn(TimeZone.UTC)
                            null -> null
                        }
                    }.maxOrNull()

            private fun holds(
                row: ItemRow,
                condition: Condition,
            ) = Evaluation(row, emptyMap(), compiled).holds(condition)

            /** A window the server won't answer is passed over if [Window.skip] says so; anything else refused fails. */
            private fun refused(
                sent: Sent,
                json: JsonElement?,
                whole: ItemRow,
                window: Window?,
            ): WindowEnd {
                fetched.failedRequests += sent.failedExchange()
                trial?.failed?.put(request.name, request.ok.filterNot { condition -> holds(whole, condition) })
                val skip = window?.skip.orEmpty()
                if (json != null && skip.isNotEmpty() && skip.all { condition -> holds(whole, condition) }) return WindowEnd.SKIPPED
                fetched.errors +=
                    if (sent.reply.status in REDIRECTS) {
                        val elsewhere =
                            sent.reply.headers["location"]
                                ?.let(::serverOf)
                                ?.let { " to $it" }
                                .orEmpty()
                        "${request.name}: the server answered ${sent.reply.status} and pointed$elsewhere, which isn't followed"
                    } else {
                        "${request.name}: the server answered ${sent.reply.status}: ${sent.reply.body.take(ERROR_LENGTH)}"
                    }
                return WindowEnd.FAILED
            }

            /** What asks for the page after this one, or null when this was the last. */
            private fun next(
                paging: Paging,
                whole: ItemRow,
                found: List<Item>,
            ): List<Pair<String, String>>? =
                when (paging.kind) {
                    PagingKind.OFFSET -> {
                        nextOffset(paging, found)
                    }

                    PagingKind.TOKEN -> {
                        nextToken(paging, Evaluation(whole, emptyMap(), compiled), previous)?.let { token ->
                            previous = token
                            if (paging.link) {
                                linkQuery(token).filter { paging.linkQuery.isEmpty() || it.first in paging.linkQuery }
                            } else {
                                listOf(
                                    paging.send to token,
                                )
                            }
                        }
                    }

                    PagingKind.LAST -> {
                        afterLast(paging, found)
                    }

                    PagingKind.OLDEST -> {
                        beforeOldest(paging, found)
                    }
                }

            private fun nextOffset(
                paging: Paging,
                found: List<Item>,
            ): List<Pair<String, String>>? {
                val full = paging.size?.let { size -> found.size >= size } ?: found.isNotEmpty()
                if (!full) return null
                offset += if (paging.pages) 1 else found.size.toLong()
                return listOf(paging.send to offset.toString())
            }

            /** The page after the last item's id or time; none after a short page. */
            private fun afterLast(
                paging: Paging,
                found: List<Item>,
            ): List<Pair<String, String>>? {
                val last = found.lastOrNull()?.takeUnless { _ -> paging.size?.let { size -> found.size < size } == true }
                val value = last?.let { lastValue(paging, it, scopes) }
                if (value == null || value == previous) return null
                previous = value
                return afterValue(paging, value)
            }

            /**
             * The page before the oldest item's time; none after an empty page, one that reaches no further back, or once
             * the times reach the last download.
             */
            private fun beforeOldest(
                paging: Paging,
                found: List<Item>,
            ): List<Pair<String, String>>? {
                val [time, value] = found.mapNotNull { timeOf(paging, it) }.minByOrNull { it.first } ?: return null
                if (oldest?.let { time >= it } == true) return null
                oldest = time
                if (timeFloor?.let { time < it } == true) return null
                return listOf(paging.send to value)
            }

            /** [item]'s time and how the server wrote it. */
            private fun timeOf(
                paging: Paging,
                item: Item,
            ): Pair<Instant, String>? {
                val value =
                    paging.read?.let { read -> Evaluation(row(item, scopes), emptyMap(), compiled).text(Value.Text("{$read}"))?.value }
                        ?: return null
                val time = paging.formats.firstNotNullOfOrNull { compiled.format(it).parse(value, TimeZone.UTC, null) }
                return (time as? EventTime.Exact)?.let { it.instant to value }
            }
        }

        /** Sends one request, waiting as the server asks: its status and body, or null if it couldn't be sent. */
        @Suppress("TooGenericExceptionCaught") // Whatever the connection throws fails this request, not the whole download.
        private suspend fun send(
            fetched: Fetched,
            path: String,
            query: List<Pair<String, String>>,
            form: List<Pair<String, String>>,
        ): Sent? {
            val request = fetched.request
            val absolute = path.startsWith("http")
            val server =
                if (absolute) {
                    path.substringBefore("://") + "://" + path.substringAfter("://").substringBefore('/')
                } else {
                    api.url
                        .trimEnd('/')
                }
            val relative = if (absolute) "/" + path.substringAfter("://").substringAfter('/', "") else path
            val unsigned =
                Unsigned(
                    request.method.uppercase(),
                    server,
                    relative,
                    query,
                    form,
                    api.headers,
                    request.name,
                    api.json,
                    request.signed,
                    api.formParameters,
                )
            var remaining = 1.minutes
            var backoff = maxOf(1L, api.pace.wait).seconds
            repeat(api.pace.tries) { attempt ->
                pace(request)
                if (heldOff) return null
                val requestedAt = clock()
                var sentRequest = false

                suspend fun exchange(): HttpReply {
                    val call = signer.sign(unsigned)
                    sentRequest = true
                    // No path or query: they may hold account numbers, a signature or a key.
                    asked++
                    showProgress()
                    downloadLogger.i { "${request.name}: ${unsigned.method}" }
                    val first = http.send(call)
                    return signer.answer(unsigned, call, first)?.let { http.send(it) } ?: first
                }
                val reply =
                    try {
                        oneAtATime?.withLock { exchange() } ?: exchange()
                    } catch (e: Exception) {
                        if (endsDownload(e)) throw e
                        if (sentRequest) fetched.failedRequests += failedExchange(request, unsigned, requestedAt)
                        fetched.errors += "${request.name}: ${e.message}"
                        return null
                    }
                if (reply.status in api.pace.tooMany && attempt < api.pace.tries - 1 && remaining.isPositive()) {
                    val header = reply.headers["retry-after"]?.trim()?.toLongOrNull() ?: 0L
                    val retryAfter = maxOf(0L, header).seconds
                    if (retryAfter > remaining) {
                        heldOff = true
                        fetched.errors +=
                            "${request.name}: the server asked to wait $retryAfter, so nothing more was asked. " +
                            "Download again after that."
                    } else {
                        val wait = maxOf(retryAfter, minOf(backoff, remaining))
                        fetched.failedRequests += failedExchange(request, unsigned, requestedAt)
                        showProgress("Rate limited on ${request.name}, retrying in $wait")
                        downloadLogger.i { "${request.name}: ${reply.status}, retrying in $wait" }
                        // Everything holds off: a server may count all that one address asks together.
                        val until = clock() + wait
                        heldUntil = heldUntil?.let { maxOf(it, until) } ?: until
                        remaining -= wait
                        backoff *= 2
                        return@repeat
                    }
                }
                val answered = clock()
                downloadLogger.i {
                    "${request.name}: ${reply.status} in ${answered - requestedAt}, ${reply.body.length} characters"
                }
                return Sent(request, unsigned, requestedAt, reply, answered)
            }
            return null
        }

        // What no other request would survive either, or must be asked of a person.
        private fun endsDownload(e: Exception) = e is MissingSecretException || e is ServerNotAllowedException || e is CancellationException

        /** Waits until [request] may be sent. One that waits for its path holds up no other path. */
        private suspend fun pace(request: Request) {
            if (request.every > 0) {
                paths.getOrPut(request.path) { Mutex() }.withLock {
                    wait(request, request.every, lastSentTo[request.path])
                    turn(request)
                }
            } else {
                turn(request)
            }
        }

        private suspend fun turn(request: Request) =
            next.withLock {
                do {
                    val held = heldUntil
                    wait(request, api.pace.every, lastSent, held)
                    // Waited out, unless another refusal has moved it on since.
                    if (heldUntil == held) heldUntil = null
                } while (heldUntil != null)
                val sent = clock()
                lastSent = sent
                lastSentTo[request.path] = sent
            }

        private suspend fun wait(
            request: Request,
            every: Long,
            last: Instant?,
            until: Instant? = null,
        ) {
            val now = clock()
            val apart = if (every > 0 && last != null) every - (now - last).inWholeMilliseconds else 0L
            val wait = maxOf(apart, until?.let { (it - now).inWholeMilliseconds } ?: 0L)
            // The general interval's short gaps come before nearly every request, and would double the log.
            if (wait >= LOGGED_WAIT_MILLIS) downloadLogger.i { "${request.name}: sleeping ${wait.milliseconds} before asking" }
            if (wait > 0) sleep(wait)
        }
    }

    /** What one request of the strategy brought. */
    private class Fetched(
        val request: Request,
    ) {
        val exchanges = mutableListOf<Exchange>()
        val failedRequests = mutableListOf<Exchange>()
        val errors = mutableListOf<String>()
        val covered = mutableMapOf<String, Instant>()
    }

    private inner class Sent(
        val request: Request,
        val unsigned: Unsigned,
        val requestedAt: Instant,
        val reply: HttpReply,
        val respondedAt: Instant,
    ) {
        fun failedExchange(): Exchange = failedExchange(request, unsigned, requestedAt)

        fun exchange(scopes: Map<String, JsonElement>): Exchange =
            Exchange(request.name, unsigned.method, unsigned.url, api.headers, requestedAt, reply.body, respondedAt, scopes, request.keep)
    }

    private fun failedExchange(
        request: Request,
        unsigned: Unsigned,
        requestedAt: Instant,
    ) = Exchange(request.name, unsigned.method, unsigned.url, api.headers, requestedAt, "", clock(), keep = false)

    private enum class WindowEnd { DONE, SKIPPED, FAILED }
}

private fun closedKey(key: String): String = "$key closed"

private fun openKey(key: String): String = "$key open"

/**
 * What a request asks, without its dates and pages: the coverage it moves. Two requests to one path with different
 * questions (`type=deposit`, `type=withdrawal`) each have their own.
 */
fun coverageKey(
    method: String,
    path: String,
    query: List<Pair<String, String>>,
): String = method.uppercase() + " " + path + query.sortedBy { it.first }.let { if (it.isEmpty()) "" else "?" + encode(it) }

/**
 * The token that asks for the next page, as it is sent: decoded if [Paging.decode]. None when it is blank, absent, or the
 * one just sent, as a server that echoes it back has nothing more.
 */
fun nextToken(
    paging: Paging,
    response: Evaluation,
    sent: String?,
): String? {
    val read = paging.read?.let { response.text(Value.Text("{$it}"))?.value } ?: return null
    val token = if (paging.decode) runCatching { percentDecode(read) }.getOrDefault(read) else read
    return token.takeIf { it.isNotBlank() && it != sent }
}

/** The query of a next-page link, which asks for that page. */
private fun linkQuery(link: String): List<Pair<String, String>> =
    link
        .substringAfter('?', "")
        .split('&')
        .filter { it.isNotEmpty() }
        .map { it.substringBefore('=').let(::percentDecode) to it.substringAfter('=', "").let(::percentDecode) }

fun percentDecode(text: String): String {
    val bytes = mutableListOf<Byte>()
    var at = 0
    while (at < text.length) {
        val c = text[at]
        if (c == '%' && ENCODED.matchesAt(text, at)) {
            bytes += text.substring(at + 1, at + HEX_END).toInt(HEX).toByte()
            at += HEX_END
        } else {
            bytes += c.toString().encodeToByteArray().toList()
            at++
        }
    }
    return bytes.toByteArray().decodeToString()
}

private val ENCODED = Regex("%[0-9A-Fa-f]{2}")
private val OK = 200..299
private val REDIRECTS = 300..399
private const val MAX_PAGES = 10_000
private const val LOGGED_WAIT_MILLIS = 500L
private const val ERROR_LENGTH = 200
private const val HEX = 16
private const val HEX_END = 3
