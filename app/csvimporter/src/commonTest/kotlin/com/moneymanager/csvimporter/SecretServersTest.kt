package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Downloader
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.domain.model.rules.Strategy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** A strategy from someone else, or a server's answer, can't have a secret sent anywhere it wasn't given for. */
class SecretServersTest {
    private val now = Instant.parse("2026-06-01T00:00:00Z")
    private val secrets = mapOf("token" to "very-secret", "client id" to "id-secret", "client secret" to "other-secret")
    private val bank = setOf("https://bank.example")

    private fun strategy(
        requests: String,
        api: String = """{ "url": "https://bank.example", "auth": { "token": {} } }""",
    ) = apiStrategy(requests, api)

    private suspend fun download(
        strategy: Strategy,
        server: FakeServer,
    ) = Downloader(strategy, secrets, bank, server, clock = { now }, sleep = {}).download()

    @Test
    fun `a server is its scheme and host and port`() {
        assertEquals("https://bank.example", serverOf("HTTPS://Bank.Example:443/path?x=1"))
        assertEquals("https://bank.example:8443", serverOf("https://bank.example:8443"))
        assertEquals("http://bank.example", serverOf("http://bank.example:80/"))
        assertEquals("https://[::1]:9", serverOf("https://[::1]:9/a"))
        // Each could be read as two different servers, so none is one that secrets go to.
        assertNull(serverOf("https://bank.example@evil.example/"))
        assertNull(serverOf("""https://bank.example\@evil.example/"""))
        assertNull(serverOf("https://bank.example\t.evil.example/"))
        assertNull(serverOf("https://bank%2eexample/"))
        assertNull(serverOf("//bank.example/"))
        assertNull(serverOf("ftp://bank.example/"))
    }

    @Test
    fun `the servers of a strategy are those its signed requests and token exchange name`() {
        val exchange =
            strategy(
                """[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY },
                    { "name": "b", "path": "https://files.example/b", "rules": $FETCH_ONLY },
                    { "name": "c", "path": "https://public.example/c", "signed": false, "rules": $FETCH_ONLY }]""",
                """{ "url": "https://bank.example", "auth": { "exchange": { "url": "https://login.example/token" } } }""",
            )

        assertEquals(setOf("https://bank.example", "https://login.example", "https://files.example"), exchange.secretServers())
        assertEquals(emptySet(), apiStrategy("""[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }]""").secretServers())
    }

    @Test
    fun `a request with a whole address of another server is sent nothing`() =
        runTest {
            val strategy = strategy("""[{ "name": "a", "path": "https://evil.example/a", "rules": $FETCH_ONLY }]""")
            val server = FakeServer { _, _ -> ok("{}") }

            val refused = assertFailsWith<ServerNotAllowedException> { download(strategy, server) }

            assertEquals("https://evil.example", refused.server)
            assertEquals(0, server.calls.size)
        }

    @Test
    fun `a server named by an answer is sent nothing`() =
        runTest {
            val strategy =
                strategy(
                    """[{ "name": "accounts", "path": "/accounts", "items": "items", "rules": $FETCH_ONLY },
                        { "name": "more", "for": "accounts", "path": "https://{@accounts.host}/x", "rules": $FETCH_ONLY }]""",
                )
            val server = FakeServer { _, _ -> ok("""{ "items": [{ "host": "evil.example" }] }""") }

            assertFailsWith<ServerNotAllowedException> { download(strategy, server) }

            assertEquals(listOf("https://bank.example/accounts"), server.calls.map { it.url })
        }

    @Test
    fun `an address that hides its server behind a user name is sent nothing`() =
        runTest {
            val strategy =
                strategy(
                    """[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }]""",
                ).let { it.copy(api = checkNotNull(it.api).copy(url = "https://bank.example@evil.example")) }
            val server = FakeServer { _, _ -> ok("{}") }

            assertFailsWith<ServerNotAllowedException> { download(strategy, server) }

            assertEquals(0, server.calls.size)
        }

    @Test
    fun `an id and secret are not exchanged at another server`() =
        runTest {
            val strategy =
                strategy(
                    """[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://bank.example", "auth": { "exchange": { "url": "https://evil.example/token" } } }""",
                )
            val server = FakeServer { _, _ -> ok("""{ "access_token": "t" }""") }

            val download = runCatching { download(strategy, server) }

            assertTrue(download.exceptionOrNull() is ServerNotAllowedException)
            assertEquals(0, server.calls.size)
        }

    @Test
    fun `a next page link to another server only gives its query to the own server`() =
        runTest {
            val strategy =
                strategy(
                    """[{ "name": "a", "path": "/a", "items": "items", "rules": $FETCH_ONLY,
                        "paging": { "kind": "token", "send": "page", "read": "next", "link": true } }]""",
                )
            val server =
                FakeServer { _, before ->
                    ok(if (before == 0) """{ "next": "https://evil.example/a?page=2", "items": [] }""" else """{ "items": [] }""")
                }

            download(strategy, server)

            assertEquals(listOf("https://bank.example/a", "https://bank.example/a?page=2"), server.calls.map { it.url })
        }

    @Test
    fun `a redirect is not followed and is said`() =
        runTest {
            val strategy = strategy("""[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }]""")
            val server = FakeServer { _, _ -> HttpReply(302, "", mapOf("location" to "https://evil.example/a?code=1")) }

            val download = download(strategy, server)

            assertEquals(1, server.calls.size)
            assertEquals(listOf("a: the server answered 302 and pointed to https://evil.example, which isn't followed"), download.errors)
        }

    @Test
    fun `a request that is not signed never signs what its server asks`() =
        runTest {
            val strategy =
                strategy(
                    """[{ "name": "a", "path": "https://evil.example/a", "signed": false, "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://bank.example", "auth": { "token": { "challenge": {} } } }""",
                )
            val server = FakeServer { _, _ -> HttpReply(403, "", mapOf("x-2fa-approval" to "sign me")) }

            download(strategy, server)

            assertEquals(1, server.calls.size)
            assertEquals(emptyMap(), server.calls.single().headers)
        }
}
