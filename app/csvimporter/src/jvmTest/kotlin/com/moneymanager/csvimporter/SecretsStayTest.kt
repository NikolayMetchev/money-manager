package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.Downloader
import com.moneymanager.apiimporter.tryServer
import com.moneymanager.credentialvault.bundleOrNull
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.database.saveImportStrategy
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.strategycatalog.StrategyFiles
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** A server on this machine that keeps the headers of what it is asked, and answers [answer]. */
private class LocalServer(
    answer: Pair<Int, Map<String, String>> = 200 to emptyMap(),
) : AutoCloseable {
    val asked = CopyOnWriteArrayList<Map<String, List<String>>>()
    var reply = answer
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                asked += exchange.requestHeaders.toMap()
                reply.second.forEach { [name, value] -> exchange.responseHeaders.add(name, value) }
                val body = "[]".toByteArray()
                exchange.sendResponseHeaders(reply.first, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
    val url = "http://127.0.0.1:${server.address.port}"

    override fun close() = server.stop(0)
}

class SecretsStayTest {
    private fun definition(url: String) =
        """
        {
          "api": {"url": "$url", "auth": {"token": {"header": "X-Token", "prefix": ""}}},
          "requests": [{"name": "accounts", "path": "/accounts", "rules": $FETCH_ONLY}]
        }
        """.trimIndent()

    @Test
    fun `the real transport does not follow a redirect with a secret`() =
        runTest {
            LocalServer().use { elsewhere ->
                LocalServer(302 to mapOf("Location" to "${elsewhere.url}/stolen")).use { bank ->
                    val strategy = StrategyJson.read(definition(bank.url).replaceFirst("{", """{ "name": "Bank", """))

                    val download = Downloader(strategy, mapOf("token" to "secret"), setOf(bank.url)).download()

                    assertEquals(1, bank.asked.size)
                    assertTrue(elsewhere.asked.isEmpty())
                    assertEquals(1, download.errors.size)
                }
            }
        }

    private suspend fun MoneyManagerDatabase.moved(url: String) = saveImportStrategy("Bank", definition(url))

    @Test
    fun `a strategy that changed or came from someone else is sent nothing until the person agrees`() =
        runTest {
            val vault = unlockedCredentialVault()
            withInMemoryLedger { database ->
                database.moved("https://bank.example")
                val connections = Connections(database, vault)
                connections.saveSecrets(connections.register("Alice", "Bank"), mapOf("token" to "secret"))

                // As when a file of the same name is added, or the library in the cloud brings a newer one.
                database.moved("https://evil.example")
                val changed = connections.list().single()
                val server = FakeServer { _, _ -> ok("[]") }

                val refused = assertFailsWith<ServerNotAllowedException> { connections.downloader(changed, server) }
                assertEquals("https://evil.example", refused.server)
                assertFailsWith<ServerNotAllowedException> { connections.tryServer(changed, http = server) }
                assertTrue(server.calls.isEmpty())
                assertEquals(setOf("https://evil.example"), connections.serversToAgree(changed))

                connections.allowServers(changed, setOf("https://evil.example"))

                assertTrue(connections.serversToAgree(changed).isEmpty())
                connections.downloader(changed, server).download()
                assertEquals("secret", server.calls.single().headers["X-Token"])
            }
        }

    @Test
    fun `secrets kept before servers were recorded are sent nowhere unasked`() =
        runTest {
            val vault = unlockedCredentialVault()
            withInMemoryLedger { database ->
                database.moved("https://bank.example")
                val connections = Connections(database, vault)
                val connection = connections.register("Alice", "Bank")
                connections.saveSecrets(connection, mapOf("token" to "secret"))
                vault.update("As an older app kept them") { bundle ->
                    val kept = checkNotNull(bundle.apiCredential("Bank", "Alice"))
                    bundle.withApiCredential(kept.copy(servers = emptyList(), createdAtEpochMillis = kept.createdAtEpochMillis + 1))
                }

                assertFailsWith<ServerNotAllowedException> { connections.downloader(connection) }
            }
        }

    @Test
    fun `a renamed strategy keeps its connections and their secrets and servers`() =
        runTest {
            val vault = unlockedCredentialVault()
            withInMemoryLedger { database ->
                database.moved("https://bank.example")
                database.saveImportStrategy("Other", definition("https://other.example"))
                val connections = Connections(database, vault)
                connections.saveSecrets(connections.register("Alice", "Bank"), mapOf("token" to "secret"))
                val files = StrategyFiles(database) { Instant.parse("2030-01-01T00:00:00Z") }

                assertFailsWith<IllegalArgumentException> { files.rename("Bank", "other", vault) }
                assertTrue(files.rename("bank", "My Bank", vault))

                assertNull(vault.bundleOrNull()?.apiCredential("Bank", "Alice"))
                val renamed = connections.list().single()
                val server = FakeServer { _, _ -> ok("[]") }
                connections.downloader(renamed, server).download()
                assertEquals("secret", server.calls.single().headers["X-Token"])
                assertEquals(listOf("My Bank", "Other"), files.stored().map { it.name }.sorted())
            }
        }
}
