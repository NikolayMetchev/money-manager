package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.Download
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.itemsByRequest
import com.moneymanager.apiimporter.read
import com.moneymanager.apiimporter.readDownload
import com.moneymanager.apiimporter.replay
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.registerConnection
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The built-in Starling API strategy, from the server's answers to the balances it books. */
class StarlingTest {
    private val strategy = builtInStrategies.single { it.name == "Starling" }

    @Test
    fun `feed items take their sign from the direction and their amounts from minor units`() =
        runTest {
            val feedCalls = mutableListOf<HttpCall>()
            val server =
                FakeServer { call, _ ->
                    when {
                        "/feed/account/" in call.url -> {
                            feedCalls += call
                            when (feedCalls.size) {
                                1 -> {
                                    HttpReply(TOO_MANY_REQUESTS, "", mapOf("retry-after" to "0"))
                                }

                                2 -> {
                                    ok(
                                        """{"feedItems":[$COFFEE],"links":{"next":"https://other.example/feed?cursor=$NEXT&pageToFetch=NEXT&limit=1"}}""",
                                    )
                                }

                                else -> {
                                    ok("""{"feedItems":[$SALARY],"links":{}}""")
                                }
                            }
                        }

                        else -> {
                            answer(call)
                        }
                    }
                }
            val download = downloader(strategy, server, NOW, TOKEN).download()
            assertTrue(download.errors.isEmpty(), "${download.errors}")
            assertEquals(3, feedCalls.size)
            val [first, retry, next] = feedCalls
            assertEquals(first.url, retry.url)
            assertTrue(first.url.substringBefore('?').endsWith("/paginated-transactions"))
            assertEquals(first.url.substringBefore('?'), next.url.substringBefore('?'))
            for (name in listOf("minTransactionTimestamp", "maxTransactionTimestamp")) {
                assertEquals(first.parameter(name), next.parameter(name))
            }
            val span =
                Instant.parse(first.parameter("maxTransactionTimestamp")!!) - Instant.parse(first.parameter("minTransactionTimestamp")!!)
            assertTrue(span > 365.days)
            assertEquals(null, first.parameter("changesSince"))
            assertEquals(NEXT, next.parameter("cursor"))
            assertEquals("NEXT", next.parameter("pageToFetch"))
            assertTrue(feedCalls.none { it.parameter("limit") != null })
            withInMemoryLedger { database ->
                database.import(download)
                assertEquals(mapOf("Starling" to "487.5", "Coffee Shop" to "12.5", "ACME Ltd" to "-500"), database.balances())
            }
        }

    @Test
    fun `a feed kept from an earlier path keeps its identifiers and the people it names`() =
        runTest {
            val output = strategy.readDownload(replay(feedPath = "$FEED_PATH/transactions-between").exchanges)
            assertTrue(output.unread.isEmpty())
            assertEquals(listOf(setOf("f1"), setOf("f2")), output.records.map { record -> record.identifiers.map { it.value }.toSet() })
            withInMemoryLedger { database ->
                database.import(replay(feedPath = "$FEED_PATH/transactions-between"))
                val coffee = database.account("Coffee Shop")
                val acme = database.account("ACME Ltd")
                assertEquals(listOf("cp-coffee"), database.identifiers(coffee))
                assertTrue(database.identifiers(acme).any { "12345678" in it })
                assertTrue(
                    database.read.entitiesQueries
                        .ownersOf(coffee)
                        .awaitAsList()
                        .isEmpty(),
                )
                val owner =
                    database.read.entitiesQueries
                        .ownersOf(acme)
                        .awaitAsList()
                        .single()
                assertEquals(database.person("ACME Ltd"), owner.person_id)
            }
        }

    @Test
    fun `the account holder owns the Starling account`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(replay(holder = true))
                val owners =
                    database.read.entitiesQueries
                        .ownersOf(database.account("Starling"))
                        .awaitAsList()
                assertEquals(listOf(database.person("Ada Lovelace")), owners.map { it.person_id })
            }
        }

    @Test
    fun `the account holder owns the Starling account when the holder was downloaded first`() =
        runTest {
            withInMemoryLedger { database ->
                val first = replay(holder = true, feed = null)
                val previous = strategy.itemsByRequest(first.exchanges)
                database.import(first)
                database.import(replay(accounts = false, earlier = previous), previous)
                val owners =
                    database.read.entitiesQueries
                        .ownersOf(database.account("Starling"))
                        .awaitAsList()
                assertEquals(listOf(database.person("Ada Lovelace")), owners.map { it.person_id })
            }
        }

    @Test
    fun `a sender named like the holder is the holder`() =
        runTest {
            withInMemoryLedger { database ->
                val first = replay(holder = true, feed = null)
                database.import(first)
                database.import(replay(feed = feed(HOLDER_SENDER)), strategy.itemsByRequest(first.exchanges))
                assertEquals(listOf("Ada Lovelace"), database.people())
            }
        }

    @Test
    fun `a declined item is kept but not counted`() =
        runTest {
            val output = strategy.readDownload(replay(feed = feed(COFFEE, SALARY, DECLINED)).exchanges)
            assertEquals(3, output.records.size)
            withInMemoryLedger { database ->
                database.import(replay(feed = feed(COFFEE, SALARY, DECLINED)))
                assertEquals("487.5", database.balances()["Starling"])
            }
        }

    @Test
    fun `senders sharing a bank account are one account whatever their ids`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(replay(feed = feed(sender("f1", "cp-one", "ACME Ltd", 1000), sender("f2", "cp-two", "ACME Limited", 2000))))
                val balances = database.balances()
                assertEquals(2, balances.size, "$balances")
                assertEquals("30", balances["Starling"])
            }
        }

    @Test
    fun `a sender joins an account a person made with its bank details`() =
        runTest {
            withInMemoryLedger { database ->
                database.numberedAccount("ACME", "040004", "12345678")
                database.import(replay())
                assertEquals(mapOf("Starling" to "487.5", "Coffee Shop" to "12.5", "ACME" to "-500"), database.balances())
            }
        }

    @Test
    fun `the Starling account joins an account a person made with its bank details`() =
        runTest {
            withInMemoryLedger { database ->
                database.numberedAccount("My Starling", OWN_SORT_CODE, OWN_NUMBER)
                database.import(replay(identifiers = true))
                assertEquals("487.5", database.balances()["My Starling"])
            }
        }

    @Test
    fun `the Starling account joins an account a person made with its IBAN`() =
        runTest {
            withInMemoryLedger { database ->
                val mine = database.createEntity(EntityKind.ACCOUNT, "My Starling", NOW.onTestDevice())
                database.addEntityFacts(mine, listOf(TypedFact.AccountId(AccountIdentifier.Iban(OWN_IBAN))), NOW.onTestDevice())
                database.import(replay(identifiers = true))
                assertEquals("487.5", database.balances()["My Starling"])
            }
        }

    @Test
    fun `the Starling account joins an account a person made with its Starling id`() =
        runTest {
            withInMemoryLedger { database ->
                val mine = database.createEntity(EntityKind.ACCOUNT, "My Starling", NOW.onTestDevice())
                database
                    .addEntityFacts(
                        mine,
                        listOf(TypedFact.AccountId(AccountIdentifier.Other("Starling account id", ACCOUNT))),
                        NOW.onTestDevice(),
                    )
                database.import(replay())
                assertEquals("487.5", database.balances()["My Starling"])
            }
        }

    @Test
    fun `the holder is the person of that name a person made`() =
        runTest {
            withInMemoryLedger { database ->
                database.createEntity(EntityKind.PERSON, "Ada Lovelace", NOW.onTestDevice())
                database.import(replay(holder = true))
                assertEquals(1, database.people().count { it == "Ada Lovelace" })
            }
        }

    @Test
    fun `the Starling account has the bank details its identifiers give`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(replay(identifiers = true))
                assertTrue(database.identifiers(database.account("Starling")).any { OWN_NUMBER in it })
            }
        }

    @Test
    fun `an item in a code nobody knows is in a new asset of that code and the rest still import`() =
        runTest {
            val mystery =
                """{"feedItemUid":"f9","amount":{"currency":"QQQ","minorUnits":900},"direction":"OUT",""" +
                    """"transactionTime":"2024-06-04T09:15:00.000Z","reference":"MYSTERY","counterPartyName":"Mystery Shop"}"""
            withInMemoryLedger { database ->
                val result = database.import(replay(feed = feed(COFFEE, mystery)))
                assertEquals(listOf("GBP", "QQQ"), result.newAssets)
                assertEquals(mapOf("Starling" to "-21.5", "Coffee Shop" to "12.5", "Mystery Shop" to "9"), database.balances())
            }
        }

    @Test
    fun `a feed reads the accounts an earlier download listed`() =
        runTest {
            withInMemoryLedger { database ->
                val first = replay(feed = null)
                val previous = strategy.itemsByRequest(first.exchanges)
                database.import(first)
                database.import(replay(accounts = false, earlier = previous), previous)
                assertEquals("487.5", database.balances()["Starling"])
            }
        }

    @Test
    fun `a later download asks only for what the last did not cover and identifiers read accounts from an earlier one`() =
        runTest {
            val server = FakeServer { call, _ -> answer(call) }
            val first = downloader(strategy, server, NOW, TOKEN).download()
            val later = downloader(strategy, server, NOW + 1.days, TOKEN).download(coverage = first.coverage)
            val feeds = server.calls.filter { "/feed/account/" in it.url }
            assertEquals(2, feeds.size)
            assertTrue(Instant.parse(feeds[1].parameter("minTransactionTimestamp")!!) > NOW - 8.days)
            assertTrue(later.errors.isEmpty())
            val identifiers =
                strategy
                    .replay(
                        listOf("$BASE/api/v2/accounts/$ACCOUNT/identifiers" to IDENTIFIERS),
                        NOW,
                        strategy.itemsByRequest(first.exchanges),
                    )
            assertEquals(1, identifiers.exchanges.size)
        }

    @Test
    fun `a reported balance is in the item currency unless it says otherwise`() =
        runTest {
            val balance =
                """{ "then": { "lines": { "balance": { "is": "balance", "account": { "name": "Starling" }, """ +
                    """"amount": { "minor": "{runningBalance}", "of": "GBP" } } } } }"""
            withInMemoryLedger { database ->
                database.import(replay(strategy = withFeedRules(balance), feed = feed(BALANCED)), using = withFeedRules(balance))
                assertEquals("-12.5", database.balances()["Starling"])
            }
        }

    @Test
    fun `a reported balance in a code nobody knows is in a new asset of that code`() =
        runTest {
            val balance =
                """{ "then": { "lines": { "balance": { "is": "balance", "account": { "name": "Starling" }, "asset": { "currency": "{balanceCcy}" }, "amount": "{runningBalance}" } } } }"""
            withInMemoryLedger { database ->
                val result =
                    database.import(replay(strategy = withFeedRules(balance), feed = feed(BALANCED)), using = withFeedRules(balance))
                assertTrue("QQQ" in result.newAssets, "$result")
                assertEquals("-12.5", database.balances()["Starling"])
            }
        }

    @Test
    fun `an item that is all fee is booked to the fee account`() =
        runTest {
            val fee =
                """{ "if": [{ "value": "{spendingCategory}", "is": "BANK_CHARGE" }], """ +
                    """"then": { "lines": { "other": { "is": "fee", "feeOf": "own" } } } }"""
            withInMemoryLedger { database ->
                database.import(replay(strategy = withFeedRules(fee), feed = feed(CHARGE)), using = withFeedRules(fee))
                assertTrue(database.balances().keys.any { "Fees" in it }, "${database.balances()}")
            }
        }

    @Test
    fun `an identifier of its own makes a second import of the same feed add nothing`() =
        runTest {
            val ref = """{ "then": { "identifiers": { "Starling reference": "{feedItemUid}" } } }"""
            withInMemoryLedger { database ->
                database.import(replay(strategy = withFeedRules(ref), feed = feed(COFFEE)), using = withFeedRules(ref))
                database.import(replay(strategy = withFeedRules(ref), feed = feed(COFFEE)), using = withFeedRules(ref))
                assertEquals(mapOf("Starling" to "-12.5", "Coffee Shop" to "12.5"), database.balances())
            }
        }

    @Test
    fun `an attribute of the Starling account lands on it`() =
        runTest {
            val type = """{ "then": { "attributes": { "Starling account type": "{@accounts.accountType}" } } }"""
            val output = withFeedRules(type).readDownload(replay(strategy = withFeedRules(type), feed = feed(COFFEE)).exchanges)
            assertEquals("PRIMARY", output.records.single().attributes["Starling account type"])
        }

    @Test
    fun `a fee that reads no amount books the item without a fee`() =
        runTest {
            val fee = """{ "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": "{noSuchFee}" } } } }"""
            withInMemoryLedger { database ->
                database.import(replay(strategy = withFeedRules(fee), feed = feed(COFFEE)), using = withFeedRules(fee))
                assertEquals(mapOf("Starling" to "-12.5", "Coffee Shop" to "12.5"), database.balances())
            }
        }

    @Test
    fun `an account owner is named by its fallback name`() =
        runTest {
            val fallback = """["{@accounts.owners[0].preferred_name}", "{@accounts.owners[0].name}"]"""
            val owner =
                StrategyJson.read(StrategyJson.write(strategy).replace(""""{@holder[*].firstName} {@holder[*].lastName}"""", fallback))
            val accounts =
                """{"accounts":[{"accountUid":"$ACCOUNT","defaultCategory":"$CATEGORY",""" +
                    """"owners":[{"user_id":"u1","name":"Ada Lovelace"}]}]}"""
            withInMemoryLedger { database ->
                database.import(replay(strategy = owner, feed = feed(COFFEE), accountsJson = accounts), using = owner)
                assertEquals(listOf("Ada Lovelace"), database.people())
            }
        }

    /** Starling with [rules] tried before its own feed rules. */
    private fun withFeedRules(vararg rules: String): Strategy {
        val added =
            rules.map {
                StrategyJson
                    .read(wrapped(it))
                    .requests
                    .single()
                    .rules
                    .first()
            }
        return strategy.copy(requests = strategy.requests.map { if (it.name == "feed") it.copy(rules = added + it.rules) else it })
    }

    private fun replay(
        strategy: Strategy = this.strategy,
        feed: String? = FEED,
        feedPath: String = "$FEED_PATH/paginated-transactions",
        accounts: Boolean = true,
        accountsJson: String = ACCOUNTS,
        holder: Boolean = false,
        identifiers: Boolean = false,
        earlier: Map<String, List<JsonElement>> = emptyMap(),
    ): Download =
        strategy
            .replay(
                listOfNotNull(
                    ("$BASE/api/v2/accounts" to accountsJson).takeIf { accounts },
                    ("$BASE/api/v2/account-holder/individual" to HOLDER).takeIf { holder },
                    ("$BASE/api/v2/accounts/$ACCOUNT/identifiers" to IDENTIFIERS).takeIf { identifiers },
                    feed?.let { "$BASE$feedPath" to it },
                ),
                NOW,
                earlier,
            ).also { assertTrue(it.errors.isEmpty(), "${it.errors}") }

    private suspend fun LedgerDatabase.import(
        download: Download,
        earlier: Map<String, List<JsonElement>> = emptyMap(),
        using: Strategy = strategy,
        saved: Boolean = true,
    ): ImportReport {
        val id = saveImportStrategy(using.name, StrategyJson.write(using))
        val connection = Connection(registerConnection("Starling ${download.hashCode()}", id), "Starling", using)
        val result = applyRequest(ImportRequest(time = NOW.onTestDevice(), downloads = listOf(connection.read(download, NOW, earlier))))
        if (saved) assertEquals(RequestStatus.SAVED, result.status, "$result")
        return result
    }

    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { it.account }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    private suspend fun LedgerDatabase.account(name: String): Long =
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .single { it.name == name }
            .id

    private suspend fun LedgerDatabase.person(name: String): Long =
        read.entitiesQueries
            .entitiesOfKind("PERSON")
            .awaitAsList()
            .single { it.name == name }
            .id

    private suspend fun LedgerDatabase.people(): List<String> =
        read.entitiesQueries
            .entitiesOfKind("PERSON")
            .awaitAsList()
            .map { it.name }

    private suspend fun LedgerDatabase.identifiers(account: Long): List<String> =
        read.entitiesQueries
            .identifiersOf(account)
            .awaitAsList()
            .map { it.identifier_value }

    private suspend fun LedgerDatabase.numberedAccount(
        name: String,
        sortCode: String,
        number: String,
    ) {
        val id = createEntity(EntityKind.ACCOUNT, name, NOW.onTestDevice())
        addEntityFacts(id, listOf(TypedFact.AccountId(AccountIdentifier.BankAccount("GB", sortCode, number))), NOW.onTestDevice())
    }

    private fun answer(call: HttpCall): HttpReply =
        when {
            "/account-holder/individual" in call.url -> ok(HOLDER)
            "/identifiers" in call.url -> ok(IDENTIFIERS)
            "/feed/account/" in call.url -> ok(FEED)
            else -> ok(ACCOUNTS)
        }

    private companion object {
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
        val TOKEN = mapOf("token" to "test-token")
        const val TOO_MANY_REQUESTS = 429
        const val BASE = "https://api.starlingbank.com"
        const val ACCOUNT = "11111111-1111-1111-1111-111111111111"
        const val CATEGORY = "22222222-2222-2222-2222-222222222222"
        const val NEXT = "33333333-3333-3333-3333-333333333333"
        const val FEED_PATH = "/api/v2/feed/account/$ACCOUNT/category/$CATEGORY"
        const val OWN_SORT_CODE = "099999"
        const val OWN_NUMBER = "55556666"
        const val OWN_IBAN = "GB00SRLG09999955556666"
        const val ACCOUNTS =
            """{"accounts":[{"accountUid":"$ACCOUNT","accountType":"PRIMARY","defaultCategory":"$CATEGORY","currency":"GBP","name":"Personal"}]}"""
        const val IDENTIFIERS =
            """{"accountIdentifier":"$OWN_NUMBER","bankIdentifier":"$OWN_SORT_CODE",""" +
                """"iban":"$OWN_IBAN","bic":"SRLGGB2L"}"""
        const val HOLDER = """{"title":"Ms","firstName":"Ada","lastName":"Lovelace"}"""
        const val COFFEE =
            """{"feedItemUid":"f1","amount":{"currency":"GBP","minorUnits":1250},"direction":"OUT","status":"SETTLED",""" +
                """"transactionTime":"2024-06-03T09:15:00.000Z","reference":"COFFEE SHOP","counterPartyType":"MERCHANT",""" +
                """"counterPartyUid":"cp-coffee","counterPartyName":"Coffee Shop"}"""
        const val SALARY =
            """{"feedItemUid":"f2","amount":{"currency":"GBP","minorUnits":50000},"direction":"IN","status":"SETTLED",""" +
                """"transactionTime":"2024-06-02T14:30:00.000Z","reference":"SALARY",""" +
                """"counterPartyType":"SENDER","counterPartyUid":"cp-acme",""" +
                """"counterPartyName":"ACME Ltd","counterPartySubEntityIdentifier":"040004","counterPartySubEntitySubIdentifier":"12345678"}"""
        const val DECLINED =
            """{"feedItemUid":"f3","amount":{"currency":"GBP","minorUnits":200000},"direction":"OUT","status":"DECLINED",""" +
                """"transactionTime":"2024-06-04T11:00:00.000Z","reference":"CRYPTO.COM","counterPartyName":"Crypto.com"}"""
        const val HOLDER_SENDER =
            """{"feedItemUid":"f1","amount":{"currency":"GBP","minorUnits":50000},"direction":"IN",""" +
                """"transactionTime":"2024-06-02T14:30:00.000Z","reference":"REPAYMENT","counterPartyType":"SENDER",""" +
                """"counterPartyUid":"cp-ada","counterPartyName":"Ada Lovelace"}"""
        const val CHARGE =
            """{"feedItemUid":"f4","amount":{"currency":"GBP","minorUnits":500},"direction":"OUT","spendingCategory":"BANK_CHARGE",""" +
                """"transactionTime":"2024-06-05T09:00:00.000Z","reference":"MONTHLY FEE"}"""
        const val BALANCED =
            """{"feedItemUid":"f1","amount":{"currency":"GBP","minorUnits":1250},"direction":"OUT",""" +
                """"transactionTime":"2024-06-03T09:15:00.000Z","reference":"COFFEE SHOP","counterPartyName":"Coffee Shop",""" +
                """"runningBalance":98765,"balanceCcy":"QQQ"}"""
        val FEED = feed(COFFEE, SALARY)

        fun feed(vararg items: String) = """{"feedItems":[${items.joinToString(",")}]}"""

        fun sender(
            id: String,
            uid: String,
            name: String,
            minor: Int,
        ) = """{"feedItemUid":"$id","amount":{"currency":"GBP","minorUnits":$minor},"direction":"IN",""" +
            """"transactionTime":"2024-06-0${id.last()}T14:30:00.000Z","reference":"PAYMENT","counterPartyType":"SENDER",""" +
            """"counterPartyUid":"$uid","counterPartyName":"$name","counterPartySubEntityIdentifier":"040004",""" +
            """"counterPartySubEntitySubIdentifier":"12345678"}"""
    }
}

/** A strategy holding [rule] beside a line it can name, so it can be read on its own. */
private fun wrapped(rule: String): String =
    """
    {
      "name": "x",
      "api": { "url": "https://x.example" },
      "requests": [
        {
          "name": "r",
          "path": "/",
          "rules": [$rule, { "then": { "lines": { "own": { "is": "own", "account": "chosen", "asset": { "currency": "GBP" }, "amount": "0" } } } }]
        }
      ]
    }
    """.trimIndent()
