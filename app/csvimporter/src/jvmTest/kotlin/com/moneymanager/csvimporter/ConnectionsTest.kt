package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.MissingSecretException
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.credentialvault.StoredApiCredential
import com.moneymanager.credentialvault.bundleOrNull
import com.moneymanager.credentialvault.testing.TEST_VAULT_PASSWORD
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class ConnectionsTest {
    @Test
    fun `two logins with one provider keep their own secrets and find them after rebuilding the database`() =
        runTest {
            val vault = unlockedCredentialVault()
            withInMemoryLedger { database ->
                database.saveImportStrategy("Bank", definition)
                val connections = Connections(database, vault)
                val one = connections.register("Alice", "Bank")
                val two = connections.register("Bob", "Bank")
                assertNotEquals(one.id, two.id)
                connections.saveSecrets(one, mapOf("token" to "alice-secret"))
                connections.saveSecrets(two, mapOf("token" to "bob-secret"))
                assertEquals(listOf("Alice", "Bob"), connections.list().map { it.name })
                assertEquals(one.id, connections.register("alice", "bank").id)
                assertFalse(vault.bundleOrNull().toString().contains("alice-secret"))
            }
            vault.lock()
            vault.unlock(TEST_VAULT_PASSWORD)
            withInMemoryLedger { database ->
                database.saveImportStrategy("Bank", definition)
                val connections = Connections(database, vault)
                assertEquals(setOf("Alice", "Bob"), connections.restore().map { it.name }.toSet())
                assertEquals(emptyList(), connections.restore())
                val two = connections.register("Bob", "Bank")
                val one = connections.register("Alice", "Bank")
                val server = FakeServer { _, _ -> ok("[]") }
                connections.downloader(one, server).download()
                connections.downloader(two, server).download()
                assertEquals(listOf("Bearer alice-secret", "Bearer bob-secret"), server.calls.map { it.headers["Authorization"] })
                connections.forgetSecrets(one)
                assertFailsWith<MissingSecretException> { connections.downloader(one, server) }
                assertNull(vault.bundleOrNull()?.apiCredential("Bank", "Alice"))
                assertEquals(
                    "bob-secret",
                    vault
                        .bundleOrNull()
                        ?.apiCredential("Bank", "Bob")
                        ?.secrets
                        ?.get("token"),
                )
            }
        }

    @Test
    fun `a new database gets the built-in strategy of a saved login`() =
        runTest {
            val vault = unlockedCredentialVault()
            val builtIn = builtInStrategies.first { it.api != null }
            withInMemoryLedger { database ->
                vault.update("Save") { bundle ->
                    bundle
                        .withApiCredential(saved(builtIn.name, "Mine"))
                        .withApiCredential(saved("No Such Bank", "Theirs"))
                }
                val connections = Connections(database, vault)
                assertEquals(listOf("Mine"), connections.restore().map { it.name })
                assertEquals(listOf(builtIn.name), connections.list().map { it.strategy.name })
                assertEquals(emptyList(), connections.restore())
            }
        }

    @Test
    fun `restores made at the same moment take turns`() =
        runTest {
            val vault = unlockedCredentialVault()
            val names = builtInStrategies.filter { it.api != null }.map { it.name }
            vault.update("Save") { bundle -> names.fold(bundle) { all, name -> all.withApiCredential(saved(name, name)) } }
            withTestLedger { ledger ->
                val restored =
                    withContext(Dispatchers.Default) {
                        List(8) { async { Connections(ledger.database, vault).restore() } }.awaitAll()
                    }
                assertEquals(names.size, restored.sumOf { it.size })
            }
        }

    private fun saved(
        strategy: String,
        name: String,
    ) = StoredApiCredential(strategyName = strategy, token = "", createdAtEpochMillis = 1, connectionName = name)

    @Test
    fun `a connection name cannot move to another provider`() =
        runTest {
            withInMemoryLedger { database ->
                database.saveImportStrategy("Bank", definition)
                database.saveImportStrategy("Other Bank", definition)
                val connections = Connections(database, unlockedCredentialVault())
                val connection = connections.register("Alice", "Bank")
                assertFailsWith<IllegalArgumentException> { connections.register("ALICE", "Other Bank") }
                assertEquals(connection, connections.list().single())
                assertFailsWith<IllegalArgumentException> { connections.saveSecrets(connection, emptyMap()) }
            }
        }

    private val definition =
        """
        {
          "api": {"url": "https://bank.example", "auth": {"token": {}}},
          "requests": [{"name": "accounts", "path": "/accounts", "rules": $FETCH_ONLY}]
        }
        """.trimIndent()
}
