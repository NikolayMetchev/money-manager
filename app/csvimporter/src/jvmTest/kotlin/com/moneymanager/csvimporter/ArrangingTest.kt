package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.connections
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.credentialvault.bundleOrNull
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.database.saveHolidayCalendar
import com.moneymanager.database.saveImportStrategy
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.CatalogueEntry
import com.moneymanager.domain.model.CatalogueIndex
import com.moneymanager.domain.model.CatalogueKind
import com.moneymanager.domain.model.CatalogueLocation
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.importer.requireSaved
import com.moneymanager.strategycatalog.CatalogueInstaller
import com.moneymanager.strategycatalog.CatalogueState
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.TEST_DEVICE
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

/** What Set-up does to connections, strategies and what was added from the catalogue. */
class ArrangingTest {
    @Test
    fun `a renamed connection keeps its secrets and a removed one loses them`() =
        runTest {
            val vault = unlockedCredentialVault()
            withInMemoryLedger { database ->
                database.saveImportStrategy("Bank", tokenDefinition)
                val connections = Connections(database, vault)
                val old = connections.register("Alice", "Bank")
                connections.register("Bob", "Bank")
                connections.saveSecrets(old, mapOf("token" to "alice-secret"))
                assertFailsWith<IllegalArgumentException> { connections.rename(old, "bob") }

                val renamed = connections.rename(old, "Alice at home")
                assertEquals(listOf("Alice at home", "Bob"), connections.list().map { it.name })
                assertNull(vault.bundleOrNull()?.apiCredential("Bank", "Alice"))
                assertEquals(
                    "alice-secret",
                    vault
                        .bundleOrNull()
                        ?.apiCredential("Bank", "Alice at home")
                        ?.secrets
                        ?.get("token"),
                )

                connections.remove(renamed)
                assertEquals(listOf("Bob"), connections.list().map { it.name })
                assertNull(vault.bundleOrNull()?.apiCredential("Bank", "Alice at home"))
                assertEquals(listOf("Bob"), database.connections(removed = true).map { it.name })
            }
        }

    @Test
    fun `a key made for a connection is kept beside the other secrets`() =
        runTest {
            val vault = unlockedCredentialVault()
            withInMemoryLedger { database ->
                database.saveImportStrategy("Bank", signingDefinition)
                val connections = Connections(database, vault)
                val connection = connections.register("Alice", "Bank")
                assertNull(connections.publicKey(connection))
                val public = connections.makeSigningKey(connection)
                connections.saveSecrets(connection, mapOf("token" to "alice-secret"))

                assertEquals(public, connections.publicKey(connection))
                val secrets = assertNotNull(vault.bundleOrNull()?.apiCredential("Bank", "Alice")).secrets
                assertEquals(setOf("token", "signing key"), secrets.keys)
            }
        }

    @Test
    fun `a removed strategy that came with the app is not offered until it is added again`() =
        runTest {
            withInMemoryLedger { database ->
                val files = StrategyFiles(database)
                val builtIn = builtInStrategies.first()
                assertEquals(true, files.remove(builtIn.name))
                assertEquals(
                    listOf(builtIn.name to true),
                    database.read.queriesQueries
                        .strategyList()
                        .awaitAsList()
                        .map { it.name to it.removed },
                )
                assertEquals(emptyList(), files.stored())

                files.add(StrategyJson.write(builtIn))
                assertEquals(listOf(builtIn.name), files.stored().map { it.name })
                assertEquals(false, files.remove("nothing of the name"))
            }
        }

    @Test
    fun `the catalogue says what was added and what changed since on either side`() =
        runTest {
            val london = CatalogueLocation("London", "Europe/London", listOf("2026-12-25"), listOf("SATURDAY", "SUNDAY"))
            val newer = london.copy(holidays = listOf("2026-12-25", "2027-01-01"))
            withInMemoryLedger { database ->
                val installer = CatalogueInstaller(database, TEST_DEVICE) { Instant.parse("2026-06-01T00:00:00Z") }
                assertEquals(CatalogueState.NOT_ADDED, installer.state(london))
                installer.previewLocation(catalogueJson.encodeToString(london)).confirm().requireSaved()
                assertEquals(CatalogueState.HAVE, installer.state(london))
                assertEquals(CatalogueState.NEWER, installer.state(newer))

                database.saveHolidayCalendar("London", TimeZone.UTC, emptySet(), setOf(DayOfWeek.SUNDAY))
                assertEquals(CatalogueState.CHANGED_HERE, installer.state(london))
                assertEquals(CatalogueState.BOTH_CHANGED, installer.state(newer))
            }
        }

    private suspend fun CatalogueInstaller.state(published: CatalogueLocation): CatalogueState {
        val text = catalogueJson.encodeToString(published)
        val entry = CatalogueEntry(published.name, CatalogueKind.LOCATION, "l.json", fileChecksum(text.encodeToByteArray()))
        return states(CatalogueIndex(listOf(entry))).single().state
    }

    private val tokenDefinition =
        """{"api": {"url": "https://bank.example", "auth": {"token": {}}},
          "requests": [{"name": "accounts", "path": "/accounts", "rules": $FETCH_ONLY}]}"""

    private val signingDefinition =
        """{"api": {"url": "https://bank.example", "auth": {"token": {"challenge": {}}}},
          "requests": [{"name": "accounts", "path": "/accounts", "rules": $FETCH_ONLY}]}"""
}
