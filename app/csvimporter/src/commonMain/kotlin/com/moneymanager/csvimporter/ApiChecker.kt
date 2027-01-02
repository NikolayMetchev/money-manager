package com.moneymanager.csvimporter

import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Encoding
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Placement
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window

/** What is wrong with the API part of a strategy: [check] gives it to [fail]. */
internal class ApiChecker(
    private val strategy: Strategy,
    private val fail: (String, String) -> Unit,
    private val checkCondition: (String, Condition) -> Unit,
    private val checkValue: (String, Value) -> Unit,
    private val checkTime: (String, Value) -> Unit,
) {
    fun check() {
        val api = strategy.api
        if (api == null) {
            fail("recognise", "a strategy is recognised by its files, or has an api")
            return
        }
        if (strategy.requests.isEmpty()) fail("requests", "an API strategy asks for something")
        if (strategy.rules.isNotEmpty()) fail("rules", "an API strategy's rules belong to its requests")
        if (strategy.text.isNotEmpty() || strategy.query != null || strategy.rowsFrom.isNotEmpty()) {
            fail("", "text, query and rowsFrom are for files")
        }
        if (!api.url.startsWith("https://") &&
            !api.url.startsWith("http://")
        ) {
            fail("api.url", "a server's address starts with https://")
        }
        checkAuth(api.auth)
        if (api.auth.secrets.isNotEmpty()) checkServers(api)
        if (api.pace.every < 0 || api.pace.wait < 0) fail("api.pace", "a time can't be below zero")
        if (api.pace.tries < 1) fail("api.pace.tries", "at least one")
        checkKept()
        val names = mutableSetOf<String>()
        strategy.requests.forEachIndexed { index, request ->
            checkRequest("requests[$index]", request, names)
            if (!names.add(request.name)) fail("requests[$index].name", "\"${request.name}\" is the name of another request")
        }
    }

    /** What a rule reads from every item of a request is read again from what was kept, so it has to be kept. */
    private fun checkKept() {
        val written = StrategyJson.write(strategy)
        strategy.requests.forEachIndexed { index, request ->
            if (!request.keep && "{@${request.name}[*]" in written) {
                fail("requests[$index].keep", "what a rule reads from every item of \"${request.name}\" has to be kept")
            }
        }
    }

    /** Secrets only go to an address that [serverOf] can read. */
    private fun checkServers(api: Api) {
        val plain = "use a plain address, such as https://api.bank.example, without a user name"
        if (api.url.startsWith("http") && serverOf(api.url) == null) fail("api.url", plain)
        api.auth.exchange
            ?.url
            ?.let { if (it.startsWith("http") && serverOf(it) == null) fail("api.auth.exchange.url", plain) }
    }

    private fun checkAuth(auth: Auth) {
        val kinds = listOfNotNull(auth.token, auth.exchange, auth.sign, auth.jwt)
        if (kinds.size > 1) fail("api.auth", "one of token, exchange, sign and jwt")
        auth.sign?.let { sign ->
            if (sign.message.isEmpty()) fail("api.auth.sign.message", "there is nothing to sign")
            checkPlacement("api.auth.sign.signature", sign.signature)
            sign.put.forEachIndexed { index, placed -> checkPlacement("api.auth.sign.put[$index]", placed.placement) }
            if (sign.encoding == Encoding.TEXT) fail("api.auth.sign.encoding", "a signature is written as hex or base64")
            if (sign.secretIs == Encoding.HEX) fail("api.auth.sign.secretIs", "a secret is text or base64")
            sign.serverTime?.let { serverTime ->
                if (!serverTime.path.startsWith('/')) fail("api.auth.sign.serverTime.path", "use a path on the server")
                checkTime("api.auth.sign.serverTime.read", serverTime.read)
            }
        }
        auth.jwt?.let { if (it.claims.isEmpty()) fail("api.auth.jwt.claims", "a JWT says something") }
        auth.secrets.filter { it.isBlank() }.forEach { _ -> fail("api.auth", "a secret has a name") }
    }

    private fun checkPlacement(
        where: String,
        placement: Placement,
    ) {
        if (listOfNotNull(placement.header, placement.query, placement.form).size != 1) {
            fail(where, "one of header, query and form")
        }
    }

    private fun checkRequest(
        where: String,
        request: Request,
        earlier: Set<String>,
    ) {
        if (request.name.isBlank()) fail("$where.name", "a request has a name")
        if (request.name == "up") fail("$where.name", "{@up.…} reads what is around an item")
        if (!request.path.startsWith("/") && !request.path.startsWith("https://")) fail("$where.path", "starts with /")
        if (request.method.uppercase() !in METHODS) fail("$where.method", "one of ${METHODS.joinToString()}")
        if (request.every < 0) fail("$where.every", "a time can't be below zero")
        request.forEach?.let { if (it !in earlier) fail("$where.for", "no earlier request is called \"$it\"") }
        request.query.forEach { [name, value] -> checkValue("$where.query.$name", value) }
        request.form.forEach { [name, value] -> checkValue("$where.form.$name", value) }
        request.conditions.forEachIndexed { index, condition -> checkCondition("$where.if[$index]", condition) }
        request.ok.forEachIndexed { index, condition -> checkCondition("$where.ok[$index]", condition) }
        request.closed.forEachIndexed { index, condition -> checkCondition("$where.closed[$index]", condition) }
        if (request.closed.isNotEmpty() && request.forEach == null) fail("$where.closed", "only what is asked for each item closes")
        val lists = listsRead(request, includeRules = false)
        lists.filter { it !in earlier && it != request.name }.forEach { fail(where, "no request is called \"$it\"") }
        request.paging?.let { checkPaging("$where.paging", it) }
        request.window?.let { checkWindow("$where.window", it) }
        val used = strategy.requests.any { it.forEach == request.name || request.name in listsRead(it) }
        if (request.rules.isEmpty() && !used && lists.isEmpty()) {
            fail("$where.rules", "a request that no rule reads and no other request uses is never needed")
        }
    }

    private fun checkPaging(
        where: String,
        paging: Paging,
    ) {
        if (paging.send.isBlank()) fail("$where.send", "the query parameter that asks for a page")
        if (paging.kind != PagingKind.OFFSET && paging.read == null) fail("$where.read", "what gives the next page")
        if (paging.kind == PagingKind.OFFSET && paging.read != null) fail("$where.read", "an offset is counted")
        if (paging.size?.let { it < 1 } == true) fail("$where.size", "at least one")
        if (paging.sizeParameter != null && paging.size == null) fail("$where.sizeParameter", "needs a size")
        if (paging.link && paging.kind != PagingKind.TOKEN) fail("$where.link", "only a token is a link")
        if (paging.pages && paging.kind != PagingKind.OFFSET) fail("$where.pages", "only an offset counts pages")
        if (paging.kind !in listOf(PagingKind.LAST, PagingKind.OLDEST) && paging.add != 0L) {
            fail("$where.add", "only the last item's id or the oldest item's time is added to")
        }
        if (paging.kind != PagingKind.LAST && paging.resume) fail("$where.resume", "only after the last item does a later download go on")
        if (paging.kind != PagingKind.OLDEST && paging.formats.isNotEmpty()) fail("$where.formats", "only the oldest item's time is read")
        if (paging.kind == PagingKind.OLDEST && paging.formats.isEmpty()) fail("$where.formats", "how the time is written")
        paging.formats.forEach { format ->
            runCatching { TimeFormat.of(format) }.onFailure { fail("$where.formats", "${it.message}") }
        }
    }

    private fun checkWindow(
        where: String,
        window: Window,
    ) {
        if (window.days?.let { it < 1 } == true) fail("$where.days", "at least one")
        if (window.goBack < 1) fail("$where.goBack", "at least one day")
        if (window.format !in WINDOW_FORMAT_NAMES) fail("$where.format", "one of ${WINDOW_FORMAT_NAMES.joinToString()}")
        if (window.overlap < 0) fail("$where.overlap", "a time can't be below zero")
        window.reached?.let { checkTime("$where.reached", it) }
        window.skip.forEachIndexed { index, condition -> checkCondition("$where.skip[$index]", condition) }
    }

    /** The requests whose every item [request] reads, to decide whether to ask and what to ask. */
    private fun listsRead(
        request: Request,
        includeRules: Boolean = true,
    ): List<String> {
        val rules = request.rules.takeIf { includeRules }.orEmpty()
        return (request.conditions + request.closed + request.ok + rules.flatMap { it.conditions }).flatMap { listsRead(it) } +
            (request.query.values + rules.flatMap { it.then.identifiers.values }).flatMap { listsRead(it) }
    }

    private fun listsRead(condition: Condition): List<String> =
        listsRead(condition.value) + condition.isAny.orEmpty().flatMap { listsRead(it) }

    private fun listsRead(value: Value): List<String> = value.columns().mapNotNull { listName(it) }
}

private val METHODS = listOf("GET", "POST", "PUT", "DELETE")

/** The ways that a window's dates can be written. */
val WINDOW_FORMAT_NAMES = listOf("iso", "seconds", "milliseconds", "date")

/** `@deposits[*].coin` reads every item `deposits` ever returned. */
internal fun listName(column: String): String? =
    column.takeIf { it.startsWith("@") && ("[*]" in it || MATCHED_LIST.matches(it)) }?.substring(1)?.substringBefore('[')
