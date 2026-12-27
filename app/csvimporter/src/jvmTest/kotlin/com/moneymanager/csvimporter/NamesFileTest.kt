package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.exportNames
import com.moneymanager.importer.mergeEntity
import com.moneymanager.strategycatalog.CatalogueInstaller
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.onTestDevice
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class NamesFileTest {
    private val at = Instant.parse("2026-06-01T00:00:00Z")

    private suspend fun MoneyManagerDatabase.typeNames() {
        val person = createEntity(EntityKind.PERSON, "Jo Bloggs", at.onTestDevice())
        val joint = createEntity(EntityKind.ACCOUNT, "Joint account", at.onTestDevice())
        addEntityFacts(
            joint,
            listOf(
                TypedFact.AccountId(AccountIdentifier.BankAccount("GB", "123456", "12345678")),
                TypedFact.Owner(person),
                TypedFact.Through("""PAYPAL \*(.+)"""),
            ),
            at.onTestDevice(),
        )
        val savings = createEntity(EntityKind.ACCOUNT, "Savings", at.onTestDevice())
        val old = createEntity(EntityKind.ACCOUNT, "Old savings", at.onTestDevice())
        mergeEntity(old, savings, at.onTestDevice())
    }

    @Test
    fun `a names file holds names identifiers owners and patterns and a merged pair is one entry`() =
        runTest {
            withInMemoryLedger { database ->
                database.typeNames()
                val export = database.exportNames("names")
                val catalogue = catalogueJson.decodeFromString<EntityCatalogue>(export.json)
                assertEquals("names", catalogue.name)
                assertEquals(
                    listOf(listOf("Joint account"), listOf("Savings", "Old savings")),
                    catalogue.accounts.map { account -> account.names.map { it.value } },
                )
                val joint = catalogue.accounts.first()
                assertEquals(listOf(AccountIdentifier.BankAccount("GB", "123456", "12345678")), joint.identifiers.map { it.value })
                assertEquals(listOf("Jo Bloggs"), joint.owners.flatMap { owner -> owner.value.names.map { it.value } })
                assertEquals(listOf("""PAYPAL \*(.+)"""), joint.through.map { it.value })
                assertEquals(listOf("Jo Bloggs"), catalogue.people.flatMap { person -> person.names.map { it.value } })
                assertEquals(1, export.accountIdentifiers)
                assertTrue(export.people > 0)
                assertFalse(export.json.contains("\"id\""))
            }
        }

    @Test
    fun `a names file makes no accounts until a source names one and then all of its entry is known`() =
        runTest {
            val json = withInMemoryLedger { database -> database.typeNames().let { database.exportNames("names").json } }
            withInMemoryLedger { database ->
                assertEquals(RequestStatus.SAVED, CatalogueInstaller(database, TEST_DEVICE) { at }.previewEntities(json).confirm().status)
                assertTrue(
                    database.entitiesQueries
                        .entitiesOfKind("ACCOUNT")
                        .awaitAsList()
                        .isEmpty(),
                )

                val strategy =
                    csvStrategy(
                        listOf("Date", "Amount"),
                        """[{"then":{"time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
                        "lines":{"own":{"is":"own","account":{"name":"Joint account"},"asset":{"currency":"GBP"},"amount":"{Amount}"},
                        "other":{"is":"claimed","account":{"name":"Shop"}}}}}]""",
                    )
                val reading = readFile(SourceFile("bank.csv", "Date,Amount\n2026-05-01,-5\n".encodeToByteArray()), at, listOf(strategy))
                assertEquals(
                    RequestStatus.SAVED,
                    database.applyRequest(ImportRequest(listOf((reading as FileReading.Read).file), at.onTestDevice())).status,
                )
                val queries = database.entitiesQueries
                val joint =
                    queries
                        .entitiesOfKind("ACCOUNT")
                        .awaitAsList()
                        .single { it.name == "Joint account" }
                        .id
                assertEquals(
                    listOf("12345678"),
                    queries.identifiersOf(joint).awaitAsList().map { it.identifier_value.substringAfterLast(' ') },
                )
                assertEquals(1, queries.ownersOf(joint).awaitAsList().size)
                assertEquals(listOf("""PAYPAL \*(.+)"""), queries.throughPatterns().awaitAsList().map { it.pattern })
                assertFalse(queries.entitiesOfKind("ACCOUNT").awaitAsList().any { it.name == "Savings" })

                val key = SourceKey(fileChecksum(json.encodeToByteArray()))
                database.applyRequest(ImportRequest(emptyList(), at.onTestDevice(), sourceChanges = mapOf(key to SourceChange.REMOVE)))
                assertTrue(queries.identifiersOf(joint).awaitAsList().isEmpty())
                assertTrue(queries.ownersOf(joint).awaitAsList().isEmpty())
            }
        }
}
