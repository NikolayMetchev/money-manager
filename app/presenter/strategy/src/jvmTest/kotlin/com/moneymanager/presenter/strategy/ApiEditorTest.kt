package com.moneymanager.presenter.strategy

import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.apiimporter.plan
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.problems
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Placed
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.previewRequest
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-10T12:00:00Z")

private const val NAME = "Example Bank"

private const val BANK =
    """
    {
      "name": "Example Bank",
      "api": { "url": "https://bank.example", "auth": { "token": {} } },
      "requests": [
        { "name": "accounts", "path": "/accounts", "items": "accounts",
          "rules": [{ "then": { "account": { "name": "{name}" } } }] },
        { "name": "payments", "path": "/accounts/{@accounts.id}/payments", "for": "accounts", "items": "payments",
          "rules": [
            { "name": "Declined", "if": [{ "value": "{status}", "is": "declined" }], "then": { "skip": "Declined" } },
            { "name": "Everything", "then": {
                "time": { "read": "{date}", "formats": ["yyyy-MM-dd"] },
                "description": "{merchant.name}",
                "lines": {
                  "own": { "is": "own", "account": { "name": "Bank" }, "asset": { "currency": "GBP" }, "amount": "{amount}" },
                  "other": { "is": "claimed", "account": { "name": "{merchant.name}" }, "amount": "-{amount}" }
                }
            } }
          ] }
      ]
    }
    """.trimIndent()

private const val ACCOUNTS = """{"accounts":[{"id":"a1","name":"Current"}]}"""

private const val PAYMENTS =
    """{"payments":[
      {"id":"p1","date":"2026-05-02","amount":"-7","status":"made","merchant":{"name":"Corner Shop"}},
      {"id":"p2","date":"2026-05-03","amount":"-2","status":"declined","merchant":{"name":"Baker"}}
    ]}"""

/** A download file of one request, as a connection's page saves it. */
private fun downloadFile(): String {
    val body = ACCOUNTS.replace("\"", "\\\"")
    val at = "\"2026-12-10T12:00:00Z\""
    val request =
        """{"request":"accounts","method":"GET","url":"https://bank.example/accounts","requestedAt":$at,"respondedAt":$at,"body":"$body"}"""
    return """{"format":"money-manager download","strategy":"$NAME","connection":"Alice","key":"download:k","producedAt":$at,
        "requests":[$request]}"""
}

private class Server : HttpTransport {
    val asked = mutableListOf<String>()

    override suspend fun send(call: HttpCall): HttpReply {
        asked += call.url
        return HttpReply(200, if (call.url.endsWith("/accounts")) ACCOUNTS else PAYMENTS)
    }
}

class ApiEditorTest {
    private suspend fun EditorSession.settled(done: (EditorState) -> Boolean): EditorState =
        withTimeout(30.seconds) { state.first { it.loaded && it.readingRows == null && done(it) } }

    /** An editor of the bank, which has a connection called Alice that downloaded once. */
    private fun bank(
        downloaded: Boolean = true,
        test: suspend (EditorSession, EditorPages, Server, Connections) -> Unit,
    ) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                StrategyFiles(database).add(BANK)
                val vault = unlockedCredentialVault()
                val connections = Connections(database, vault) { NOW }
                val connection = connections.register("Alice", NAME)
                connections.saveSecrets(connection, mapOf("token" to "very secret"))
                val server = Server()
                if (downloaded) {
                    val prepared = connections.prepareDownload(connection, server)
                    val request = ImportRequest(time = NOW.onTestDevice(), downloads = listOf(prepared.batch))
                    database.previewRequest(request).confirm()
                    server.asked.clear()
                }
                val pages = EditorPages(ledger, TEST_STAMP, vault) { server }
                val session = EditorSession(pages, NAME, null, CoroutineScope(Dispatchers.Unconfined))
                session.settled { !downloaded || it.reading != null }
                test(session, pages, server, connections)
            }
        }
    }

    private fun Strategy.withPayments(edit: (Rule) -> Rule): Strategy =
        changed(RuleList.Request(1), RuleChange.Replace(1, edit(requests[1].rules[1])))

    @Test
    fun `a download is the sample and each request has its items`() =
        bank { session, _, _, _ ->
            val opened = session.state.value
            assertEquals(1, opened.itemCount("accounts"))
            assertEquals(2, opened.itemCount("payments"))
            assertEquals("3 items: 1 record, 1 left out. Every item is read.", opened.reading?.verdict)
            assertEquals(listOf("Alice"), opened.connections.map { it.name })

            session.chooseRequest(1)
            val payments = session.state.value
            assertEquals(listOf(1, 2), payments.rows.map { it.number })
            assertTrue("merchant.name" in assertNotNull(payments.shown).columns)
            val detail = assertNotNull(payments.shown?.detail(payments.rows.first().row))
            assertEquals("\"Corner Shop\"", detail.parts.single { it.label == "Description" }.value)
            assertEquals(1, detail.parts.single { it.label == "Description" }.rule)
            val columns = assertNotNull(payments.shown).columns
            assertTrue(columns.indexOf("amount") in detail.used)
            val given = payments.shown?.givenView(payments.rows.first().row, Value.Text("{amount}"), 1, ValueKind.MOVED)
            assertEquals("On item 1: \"-7\", money out, from amount", given?.inWords(1, "item"))
            val use = assertNotNull(payments.shown).ruleUse(textRules = false)
            assertEquals(RuleUse(1, alwaysSaidFirst = false), use[0])
            assertEquals(RuleUse(1, alwaysSaidFirst = false), use[1])
            assertEquals(
                "Holds for 1 of 2 items",
                payments.shown?.holdsFor(
                    payments.draft!!
                        .requests[1]
                        .rules[0]
                        .conditions,
                    0,
                ),
            )
            assertTrue("merchant.name" in payments.names(RuleList.Request(1)))
            assertTrue("@accounts.id" in payments.names(RuleList.Request(1)))
        }

    @Test
    fun `a changed rule of a request shows which records differ and can be saved`() =
        bank { session, pages, _, _ ->
            session.chooseRequest(1)
            session.change { strategy -> strategy.withPayments { it.copy(then = it.then.copy(description = Value.Text("{id}"))) } }
            val changed = session.settled { it.changes?.differences?.isNotEmpty() == true }
            val difference = assertNotNull(changed.changes).differences.single()
            assertEquals("Corner Shop", difference.before)
            assertEquals("p1", difference.after)
            session.save()
            session.settled { it.notice == "Saved" }
            assertEquals(
                Value.Text("{id}"),
                pages
                    .open(NAME)
                    ?.strategy
                    ?.requests
                    ?.get(1)
                    ?.rules
                    ?.get(1)
                    ?.then
                    ?.description,
            )
        }

    @Test
    fun `a download file of the computer is tried`() =
        bank(downloaded = false) { session, _, _, _ ->
            assertNull(session.state.value.reading)
            session.chooseFile("alice.json", downloadFile().encodeToByteArray())
            val state = session.settled { it.reading != null }
            assertEquals(1, state.itemCount("accounts"))
        }

    @Test
    fun `what a changed rule would add to a kept download is shown as a report and nothing is saved`() =
        bank { session, _, _, _ ->
            session.chooseRequest(1)
            session.change { strategy -> strategy.withPayments { it.copy(then = it.then.copy(description = Value.Text("{id}"))) } }
            session.settled { it.changes?.differences?.isNotEmpty() == true }
            assertTrue(session.state.value.addable)

            session.checking.wouldAdd(assertNotNull(session.added))
            val shown = session.settled { !it.workingOut }

            assertNull(shown.notice)
            val difference = assertNotNull(shown.wouldAdd).differences.single()
            assertEquals("Corner Shop", difference.before?.description)
            assertEquals("p1", difference.after?.description)
        }

    @Test
    fun `what a download file of the computer would add is shown as a report`() =
        bank(downloaded = false) { session, _, _, connections ->
            session.chooseFile("alice.json", downloadFile().encodeToByteArray())
            session.settled { it.reading != null }

            session.checking.wouldAdd(assertNotNull(session.added))
            val shown = session.settled { !it.workingOut }

            assertNull(shown.notice)
            assertEquals(listOf("Current"), assertNotNull(shown.wouldAdd).newAccounts.map { it.name })
            assertEquals(1, connections.list().size)
        }

    @Test
    fun `a try of the server sends one page with a connection and becomes the sample`() =
        bank(downloaded = false) { session, _, server, _ ->
            session.server.start()
            assertNotNull(session.state.value.trying)
            assertEquals(
                "Alice: token will be sent to https://bank.example",
                session.state.value.draft
                    ?.sendingSentence("Alice"),
            )
            session.server.send()
            val state = session.settled { it.trying?.result != null && it.reading != null }
            assertEquals(2, server.asked.size)
            val result = assertNotNull(state.trying?.result)
            assertTrue(result.calls.all { it.headers["Authorization"] == "Bearer {token}" })
            assertEquals("A try of the server", state.sample)
            assertFalse(state.addable)
            assertEquals(2, state.itemCount("payments"))
        }

    @Test
    fun `typed secrets are used for one try alone`() =
        bank(downloaded = false) { session, _, server, _ ->
            session.server.start()
            session.server.withConnection(null)
            session.server.type("token", "typed secret")
            session.server.send()
            val state = session.settled { it.trying?.result != null }
            assertTrue(assertNotNull(state.trying?.result).calls.none { "typed secret" in it.headers.values.joinToString() })
            assertEquals(2, server.asked.size)
        }

    @Test
    fun `a try that would ask another server waits for agreement`() =
        bank(downloaded = false) { session, _, server, connections ->
            session.change { it.withApi { copy(url = "https://elsewhere.example") } }
            session.server.start()
            session.server.send()
            val held = session.settled { it.trying?.toAgree?.isNotEmpty() == true }
            assertEquals(setOf("https://elsewhere.example"), held.trying?.toAgree)
            assertTrue(server.asked.isEmpty())
            session.server.send()
            session.settled { it.trying?.result != null }
            assertTrue(server.asked.all { it.startsWith("https://elsewhere.example") })
            assertEquals(emptySet(), connections.serversToAgree(connections.list().single(), assertNotNull(session.state.value.draft)))
        }

    @Test
    fun `requests are added renamed moved and removed with what reads them`() =
        bank { session, _, _, _ ->
            val strategy = assertNotNull(session.state.value.draft)
            assertFalse(strategy.canMoveRequest(1, -1))
            val renamed = strategy.withRequestRenamed(0, "pots")
            assertEquals("pots", renamed.requests[1].forEach)
            assertEquals("/accounts/{@pots.id}/payments", renamed.requests[1].path)
            assertEquals(strategy, strategy.withRequestRenamed(0, "payments"))
            session.change { it.withRequestAdded() }
            assertEquals(
                listOf("accounts", "payments", "request 3"),
                session.state.value.draft
                    ?.requests
                    ?.map { it.name },
            )
            session.change { it.withRequestMoved(2, -1) }
            assertEquals(
                listOf("accounts", "request 3", "payments"),
                session.state.value.draft
                    ?.requests
                    ?.map { it.name },
            )
            session.removeRequest(1)
            assertEquals(
                listOf("accounts", "payments"),
                session.state.value.draft
                    ?.requests
                    ?.map { it.name },
            )
        }

    @Test
    fun `pages and dates are said with their first two addresses`() {
        val strategy = StrategyJson.read(BANK)
        val dated =
            strategy.requests[1].copy(
                window =
                    Window(from = "start", to = "end", days = 90, goBack = 2000, format = "date"),
                paging =
                    Paging(PagingKind.OFFSET, "page", pages = true, size = 100),
            )
        val plan = strategy.plan(dated, NOW)
        // Windows start at multiples of 90 days, so there is one more or less by the day.
        val windows = assertNotNull(plan.windows)
        assertTrue(windows in 23..24, windows.toString())
        assertEquals("The first download asks for 2,000 days, in $windows windows of 90.", assertNotNull(dated.window).sentence(plan))
        assertEquals("Asks for the next page with page, counted in pages, 100 at a time.", assertNotNull(dated.paging).sentence())
        assertEquals(2, plan.addresses.size)
        assertTrue(plan.addresses.all { it.startsWith("https://bank.example/accounts/{@accounts.id}/payments?start=") })
    }

    @Test
    fun `paging by the oldest item is said with its first two addresses`() {
        val monzo = builtInStrategies.single { it.name == "Monzo" }
        val transactions = monzo.requests.single { it.name == "transactions" }
        val addresses = monzo.plan(transactions, NOW).addresses
        assertEquals(2, addresses.size)
        assertTrue(addresses.last().endsWith("before={the oldest created}"), addresses.toString())
        assertEquals(
            "Asks for older items with before, the oldest created so far, 100 at a time, until a page is empty.",
            assertNotNull(transactions.paging).sentence(),
        )
    }

    // What the old editors of APIs did.

    /** A rule whose condition says nothing to compare with yet. */
    private fun unfinished() = Rule(conditions = listOf(Condition(value = Value.Text("{status}"))), then = Then())

    private fun builtIn(name: String) = builtInStrategies.single { it.name == name }

    private val apiStrategies = builtInStrategies.filter { it.api != null }

    /** A strategy saved as its file and read back. */
    private fun Strategy.reopened(): Strategy = StrategyJson.read(StrategyJson.write(this))

    @Test
    fun `every rule of every built in API strategy is in the list of its request`() {
        assertTrue(apiStrategies.size > 5)
        for (strategy in apiStrategies) {
            val shown = strategy.requests.indices.flatMap { strategy.rulesOf(RuleList.Request(it)) }
            assertEquals(strategy.requests.flatMap { it.rules }, shown, strategy.name)
        }
    }

    @Test
    fun `changing the rules of one request leaves the others`() {
        val binance = builtIn("Binance")
        val edited = binance.changed(RuleList.Request(1), RuleChange.Add)
        edited.requests.forEachIndexed { index, request ->
            val more = if (index == 1) listOf(Rule(then = Then())) else emptyList()
            assertEquals(binance.requests[index].rules + more, request.rules, request.name)
        }
    }

    @Test
    fun `an incomplete rule is a problem of its request alone`() {
        val kraken = builtIn("Kraken")
        val index = kraken.requests.indexOfLast { it.rules.isNotEmpty() }
        val broken =
            kraken.changed(RuleList.Request(index), RuleChange.Add).let { added ->
                val at = added.requests[index].rules.lastIndex
                added.changed(RuleList.Request(index), RuleChange.Replace(at, unfinished()))
            }
        val problems = broken.problems()
        assertTrue(problems.isNotEmpty())
        assertTrue(problems.all { it.path.startsWith("requests[$index].rules") }, problems.toString())
    }

    @Test
    fun `dates pages and earlier paths are changed and kept`() {
        val starling = builtIn("Starling")
        val index = starling.requests.indexOfFirst { it.window != null }
        val request = starling.requests[index]
        val window = assertNotNull(request.window)
        val changed =
            starling
                .withRequest(
                    index,
                    request.copy(
                        window = window.copy(days = 90),
                        earlierPaths = listOf("/older/{@accounts.accountUid}"),
                        paging =
                            Paging(PagingKind.TOKEN, "pageToFetch", read = "{next}", link = true),
                    ),
                ).reopened()
        assertEquals(90, changed.requests[index].window?.days)
        assertEquals(listOf("/older/{@accounts.accountUid}"), changed.requests[index].earlierPaths)
        assertEquals("pageToFetch", changed.requests[index].paging?.send)
    }

    @Test
    fun `a request for each item of another is made and reopened as Coinbase has it`() {
        val coinbase = builtIn("Coinbase")
        val index = coinbase.requests.indexOfFirst { it.forEach != null }
        val request = coinbase.requests[index]
        val without = coinbase.withRequest(index, request.copy(forEach = null))
        val made = without.withRequest(index, without.requests[index].copy(forEach = request.forEach))
        assertEquals(coinbase, made.reopened())
    }

    @Test
    fun `the servers clock and a header are made and reopened as Bybit has them`() {
        val bybit = builtIn("Bybit")
        val api = assertNotNull(bybit.api)
        val sign = assertNotNull(api.auth.sign)
        val bare = bybit.withApi { copy(headers = emptyMap(), auth = auth.copy(sign = sign.copy(serverTime = null))) }
        val [name, value] = api.headers.entries.single()
        val made =
            bare.withApi {
                copy(
                    headers = headers.added(value).renamedAt(0, name),
                    auth = auth.copy(sign = assertNotNull(auth.sign).copy(serverTime = sign.serverTime)),
                )
            }
        assertEquals(bybit, made.reopened())
    }

    @Test
    fun `a parameter added before signing is made and reopened as Binance has it`() {
        val binance = builtIn("Binance")
        val sign = assertNotNull(binance.api?.auth?.sign)
        val bare = binance.withApi { copy(auth = auth.copy(sign = sign.copy(put = emptyList()))) }
        val made =
            bare.withApi {
                copy(
                    auth =
                        auth
                            .copy(
                                sign = assertNotNull(auth.sign).copy(put = sign.put.map { Placed(it.header, it.query, it.form, it.value) }),
                            ),
                )
            }
        assertEquals(binance, made.reopened())
    }

    @Test
    fun `a request that is not kept or signed is made and reopened as Binance has its list of pairs`() {
        val binance = builtIn("Binance")
        val index = binance.requests.indexOfFirst { it.name == "pairs" }
        val pairs = binance.requests[index]
        assertFalse(pairs.keep)
        assertFalse(pairs.signed)
        val plain = binance.withRequest(index, pairs.copy(keep = true, signed = true))
        assertEquals(binance, plain.withRequest(index, plain.requests[index].copy(keep = false, signed = false)).reopened())
    }

    @Test
    fun `pairs to ask about are made of downloaded assets and fixed quotes`() {
        val binance = builtIn("Binance")
        val trades = binance.requests.single { it.name == "trades" }
        assertEquals("pairs", trades.forEach)
        val columns =
            trades.conditions
                .flatMap { it.isAny.orEmpty() }
                .filterIsInstance<Value.Text>()
                .map { it.template }
        assertTrue("{@holdings[*].asset}" in columns)
        assertTrue("{@deposits[*].coin}" in columns)
        assertEquals(binance, binance.reopened())
    }

    @Test
    fun `what the wallet holds is a balance line of a rule that is saved`() {
        val binance = builtIn("Binance")
        val index = binance.requests.indexOfFirst { request -> request.rules.any { it.then.allBalances == true } }
        val rules = binance.requests[index].rules
        val at = rules.indexOfFirst { it.then.allBalances == true }
        val line = rules[at].then.lines.getValue("balance")
        assertEquals(LineIs.BALANCE, line.standing)
        val without = binance.changed(RuleList.Request(index), RuleChange.Replace(at, rules[at].copy(then = Then(skip = Value.Text("x")))))
        val made = without.changed(RuleList.Request(index), RuleChange.Replace(at, rules[at]))
        assertEquals(binance, made.reopened())
    }

    @Test
    fun `every built in API strategy survives the editor unchanged`() {
        for (strategy in apiStrategies) {
            assertEquals(strategy, strategy.reopened(), strategy.name)
            assertEquals(emptyList(), strategy.problems(), strategy.name)
        }
    }

    @Test
    fun `an API strategy needs no more than a name an address and a request`() {
        val made =
            StrategyJson.read(
                """{"name":"New","api":{"url":"https://api.example"},
                   "requests":[{"name":"payments","path":"/payments","rules":[{"then":{"skip":"only fetched"}}]}]}""",
            )
        assertEquals(emptyList(), made.problems())
        assertEquals(Auth(), made.api?.auth)
    }

    @Test
    fun `a request rule that is half typed blocks saving`() =
        bank { session, _, _, _ ->
            session.chooseRequest(1)
            session.change { strategy -> strategy.withPayments { it.copy(conditions = unfinished().conditions) } }
            val broken = session.state.value
            assertFalse(broken.canSave)
            assertTrue(broken.saveLabel.startsWith("Save ("))
        }
}
