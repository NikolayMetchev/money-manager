package com.moneymanager.core.strategy

/** What is wrong with the API part of a strategy: [check] adds it to [problems]. */
internal class ApiChecker(
    private val strategy: Strategy,
    private val problems: MutableList<String>,
    private val checkCondition: (String, Condition) -> Unit,
    private val checkValue: (String, Value) -> Unit,
    private val checkTime: (String, Value) -> Unit,
) {
    fun check() {
        val api = strategy.api
        if (api == null) {
            problems += "recognise: a strategy is recognised by its files, or has an api"
            return
        }
        if (strategy.requests.isEmpty()) problems += "requests: an API strategy asks for something"
        if (strategy.rules.isNotEmpty()) problems += "rules: an API strategy's rules belong to its requests"
        if (strategy.text.isNotEmpty() || strategy.query != null || strategy.rowsFrom.isNotEmpty()) {
            problems += "text, query and rowsFrom are for files"
        }
        if (!api.url.startsWith("https://") &&
            !api.url.startsWith("http://")
        ) {
            problems += "api.url: a server's address starts with https://"
        }
        checkAuth(api.auth)
        if (api.pace.every < 0 || api.pace.wait < 0) problems += "api.pace: a time can't be below zero"
        if (api.pace.tries < 1) problems += "api.pace.tries: at least one"
        val names = mutableSetOf<String>()
        strategy.requests.forEachIndexed { index, request ->
            checkRequest("requests[$index]", request, names)
            if (!names.add(request.name)) problems += "requests[$index].name: \"${request.name}\" is the name of another request"
        }
    }

    private fun checkAuth(auth: Auth) {
        val kinds = listOfNotNull(auth.token, auth.exchange, auth.sign, auth.jwt)
        if (kinds.size > 1) problems += "api.auth: one of token, exchange, sign and jwt"
        auth.sign?.let { sign ->
            if (sign.message.isEmpty()) problems += "api.auth.sign.message: there is nothing to sign"
            checkPlacement("api.auth.sign.signature", sign.signature)
            sign.put.forEachIndexed { index, placed -> checkPlacement("api.auth.sign.put[$index]", placed.placement) }
            if (sign.encoding == Encoding.TEXT) problems += "api.auth.sign.encoding: a signature is written as hex or base64"
            if (sign.secretIs == Encoding.HEX) problems += "api.auth.sign.secretIs: a secret is text or base64"
            sign.serverTime?.let { serverTime ->
                if (!serverTime.path.startsWith('/')) problems += "api.auth.sign.serverTime.path: use a path on the server"
                checkTime("api.auth.sign.serverTime.read", serverTime.read)
            }
        }
        auth.jwt?.let { if (it.claims.isEmpty()) problems += "api.auth.jwt.claims: a JWT says something" }
        auth.secrets.filter { it.isBlank() }.forEach { _ -> problems += "api.auth: a secret has a name" }
    }

    private fun checkPlacement(
        where: String,
        placement: Placement,
    ) {
        if (listOfNotNull(placement.header, placement.query, placement.form).size != 1) {
            problems += "$where: one of header, query and form"
        }
    }

    private fun checkRequest(
        where: String,
        request: Request,
        earlier: Set<String>,
    ) {
        if (request.name.isBlank()) problems += "$where.name: a request has a name"
        if (!request.path.startsWith("/") && !request.path.startsWith("https://")) problems += "$where.path: starts with /"
        if (request.method.uppercase() !in METHODS) problems += "$where.method: one of ${METHODS.joinToString()}"
        request.forEach?.let { if (it !in earlier) problems += "$where.for: no earlier request is called \"$it\"" }
        request.query.forEach { [name, value] -> checkValue("$where.query.$name", value) }
        request.form.forEach { [name, value] -> checkValue("$where.form.$name", value) }
        request.conditions.forEachIndexed { index, condition -> checkCondition("$where.if[$index]", condition) }
        request.ok.forEachIndexed { index, condition -> checkCondition("$where.ok[$index]", condition) }
        val lists = listsRead(request, includeRules = false)
        lists.filter { it !in earlier && it != request.name }.forEach { problems += "$where: no request is called \"$it\"" }
        request.paging?.let { checkPaging("$where.paging", it) }
        request.window?.let { checkWindow("$where.window", it) }
        val used = strategy.requests.any { it.forEach == request.name || request.name in listsRead(it) }
        if (request.rules.isEmpty() && !used && lists.isEmpty()) {
            problems += "$where.rules: a request that no rule reads and no other request uses is never needed"
        }
    }

    private fun checkPaging(
        where: String,
        paging: Paging,
    ) {
        if (paging.send.isBlank()) problems += "$where.send: the query parameter that asks for a page"
        if (paging.kind != PagingKind.OFFSET && paging.read == null) problems += "$where.read: what gives the next page"
        if (paging.kind == PagingKind.OFFSET && paging.read != null) problems += "$where.read: an offset is counted"
        if (paging.size != null && paging.size < 1) problems += "$where.size: at least one"
        if (paging.sizeParameter != null && paging.size == null) problems += "$where.sizeParameter: needs a size"
        if (paging.link && paging.kind != PagingKind.TOKEN) problems += "$where.link: only a token is a link"
        if (paging.pages && paging.kind != PagingKind.OFFSET) problems += "$where.pages: only an offset counts pages"
        if (paging.kind != PagingKind.LAST && (paging.add != 0L || paging.formats.isNotEmpty())) {
            problems += "$where: add and formats are for the last item"
        }
        paging.formats.forEach { format ->
            runCatching { TimeFormat.of(format) }.onFailure { problems += "$where.formats: ${it.message}" }
        }
    }

    private fun checkWindow(
        where: String,
        window: Window,
    ) {
        if (window.days != null && window.days < 1) problems += "$where.days: at least one"
        if (window.goBack < 1) problems += "$where.goBack: at least one day"
        if (window.format !in WINDOW_FORMATS) problems += "$where.format: one of ${WINDOW_FORMATS.joinToString()}"
        window.skip.forEachIndexed { index, condition -> checkCondition("$where.skip[$index]", condition) }
    }

    /** The requests whose every item [request] reads, to decide whether to ask and what to ask. */
    private fun listsRead(
        request: Request,
        includeRules: Boolean = true,
    ): List<String> {
        val rules = request.rules.takeIf { includeRules }.orEmpty()
        return (request.conditions + request.ok + rules.flatMap { it.conditions }).flatMap { listsRead(it) } +
            (request.query.values + rules.flatMap { it.then.identifiers.values }).flatMap { listsRead(it) }
    }

    private fun listsRead(condition: Condition): List<String> =
        listsRead(condition.value) + condition.isAny.orEmpty().flatMap { listsRead(it) }

    private fun listsRead(value: Value): List<String> = value.columns().mapNotNull { listName(it) }
}

private val METHODS = listOf("GET", "POST", "PUT", "DELETE")
internal val WINDOW_FORMATS = listOf("iso", "seconds", "milliseconds", "date")

/** `@deposits[*].coin` reads every item `deposits` ever returned. */
internal fun listName(column: String): String? =
    column.takeIf { it.startsWith("@") && ("[*]" in it || MATCHED_LIST.matches(it)) }?.substring(1)?.substringBefore('[')
