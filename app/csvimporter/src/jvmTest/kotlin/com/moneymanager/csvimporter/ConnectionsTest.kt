package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.MissingSecretException
import com.moneymanager.credentialvault.bundleOrNull
import com.moneymanager.credentialvault.testing.TEST_VAULT_PASSWORD
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importer.saveImportStrategy
import kotlinx.coroutines.test.runTest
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
