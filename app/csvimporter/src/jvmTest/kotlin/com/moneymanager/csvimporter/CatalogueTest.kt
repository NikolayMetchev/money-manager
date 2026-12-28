package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.CatalogueEntry
import com.moneymanager.domain.model.CatalogueIndex
import com.moneymanager.domain.model.CatalogueKind
import com.moneymanager.domain.model.CatalogueLocation
import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.strategycatalog.Catalogue
import com.moneymanager.strategycatalog.CatalogueInstaller
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.onTestDevice
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

class CatalogueTest {
    @Test
    fun `a big catalogue keeps its original file and reads only the assets a source uses`() =
        runTest {
            withInMemoryLedger { database ->
                val installer = CatalogueInstaller(database, TEST_DEVICE) { at }
                val bitcoin =
                    AssetRecord(
                        listOf(Fact("Bitcoin")),
                        listOf(Fact(AssetIdentifier.Ticker("BTC")), Fact(AssetIdentifier.Ticker("XBT"))),
                    )
                val assets = listOf(bitcoin) + (1..100).map { AssetRecord(listOf(Fact("Unused $it"))) }
                val catalogue = catalogueJson.encodeToString(EntityCatalogue("Assets", assets))
                val saved = installer.previewEntities(catalogue).confirm()
                assertEquals(RequestStatus.SAVED, saved.status)
                val source =
                    database.read.cataloguesQueries
                        .activeCatalogueDocuments()
                        .awaitAsOne()
                        .source_id
                assertEquals(
                    catalogue,
                    database.read.filesQueries
                        .originalFile(source)
                        .awaitAsOne()
                        .decodeToString(),
                )
                assertTrue(
                    database.read.cataloguesQueries
                        .catalogueEntries(source)
                        .awaitAsList()
                        .isEmpty(),
                )

                val strategy =
                    csvStrategy(
                        listOf("Date", "Amount"),
                        """[{"then":{"time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
                    "lines":{"own":{"is":"own","account":{"name":"Exchange"},"asset":{"ticker":"XBT"},"amount":"{Amount}"},
                    "other":{"is":"claimed","account":{"name":"Other"}}}}}]""",
                    )
                val reading = readFile(SourceFile("trade.csv", "Date,Amount\n2026-05-01,1\n".encodeToByteArray()), at, listOf(strategy))
                val file = (reading as FileReading.Read).file
                assertEquals(RequestStatus.SAVED, database.applyRequest(ImportRequest(listOf(file), at.onTestDevice())).status)
                assertEquals(
                    listOf(0L),
                    database.read.cataloguesQueries
                        .catalogueEntries(source)
                        .awaitAsList(),
                )
                assertEquals(
                    listOf("Bitcoin"),
                    database.read.entitiesQueries
                        .entitiesOfKind("ASSET")
                        .awaitAsList()
                        .map { it.name },
                )
                assertTrue(!installer.previewEntities(catalogue).report.changed)
            }
        }

    @Test
    fun `a catalogue person is recorded once a file names them`() =
        runTest {
            withInMemoryLedger { database ->
                val people = listOf("Jo Bloggs", "Unused person").map { PersonRecord(listOf(Fact(it))) }
                val catalogue = catalogueJson.encodeToString(EntityCatalogue("People", people = people))
                CatalogueInstaller(database, TEST_DEVICE) { at }.previewEntities(catalogue).confirm().requireSaved()
                val strategy =
                    csvStrategy(
                        listOf("Date", "Amount"),
                        """[{"then":{"time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
                    "lines":{"own":{"is":"own","account":{"name":"Bank","owner":{"name":"Jo Bloggs"}},"asset":{"currency":"GBP"},
                    "amount":"{Amount}"},"other":{"is":"claimed","account":{"name":"Other"}}}}}]""",
                    )
                val reading = readFile(SourceFile("bank.csv", "Date,Amount\n2026-05-01,1\n".encodeToByteArray()), at, listOf(strategy))
                val file = (reading as FileReading.Read).file
                assertEquals(RequestStatus.SAVED, database.applyRequest(ImportRequest(listOf(file), at.onTestDevice())).status)
                val source =
                    database.read.cataloguesQueries
                        .activeCatalogueDocuments()
                        .awaitAsOne()
                        .source_id
                assertEquals(
                    listOf(0L),
                    database.read.cataloguesQueries
                        .catalogueEntries(source)
                        .awaitAsList(),
                )
            }
        }

    @Test
    fun `a catalogue verifies a download and installs its strategy and location`() =
        runTest {
            val strategy =
                csvStrategy(listOf("Date", "Amount"), """[{"then":{"time":{"read":"{Date}","formats":["yyyy-MM-dd"]},$PAYMENT}}]""")
            val text = StrategyJson.write(strategy)
            val entry = CatalogueEntry(strategy.name, CatalogueKind.STRATEGY, "test.json", fileChecksum(text.encodeToByteArray()))
            val index = CatalogueIndex(listOf(entry))
            val server =
                FakeServer { call, _ ->
                    ok(if (call.url.endsWith("index.json")) Json.encodeToString(index) else text)
                }
            val catalogue = Catalogue(server)
            assertEquals(index, catalogue.index())
            val artifact = catalogue.artifact(entry)
            assertEquals(text, artifact)
            assertFailsWith<IllegalArgumentException> { catalogue.artifact(entry.copy(checksum = "wrong")) }
            withInMemoryLedger { database ->
                val installer = CatalogueInstaller(database, TEST_DEVICE) { at }
                installer.installStrategy(artifact)
                assertEquals(
                    strategy.name,
                    database.read.strategiesQueries
                        .availableStrategies()
                        .awaitAsOne()
                        .name,
                )
                val location = CatalogueLocation("London", "Europe/London", listOf("2026-12-25"), listOf("SATURDAY", "SUNDAY"))
                installer.previewLocation(Json.encodeToString(location)).confirm().requireSaved()
                val id =
                    database.read.settingsQueries
                        .calendarByName("London")
                        .awaitAsOne()
                        .id
                assertEquals(
                    listOf("2026-12-25"),
                    database.read.settingsQueries
                        .calendarHolidays(id)
                        .awaitAsList(),
                )
            }
        }

    @Test
    fun `an entry this version can't read doesn't stop the others from being listed`() =
        runTest {
            val known = """{"name":"Assets","kind":"ASSETS","file":"a.json","checksum":"sum","addedLater":true}"""
            val newKind = """{"name":"Later","kind":"HOLIDAY_CALENDAR","file":"b.json","checksum":"sum"}"""
            val versionOne = """{"name":"Older","kind":"ASSETS","fileName":"c.json","contentHash":"sum"}"""
            var published = """{"entries":[$newKind,$known,$versionOne]}"""
            val catalogue = Catalogue(FakeServer { _, _ -> ok(published) })
            assertEquals(listOf(CatalogueEntry("Assets", CatalogueKind.ASSETS, "a.json", "sum")), catalogue.index().entries)

            published = """{"entries":[$newKind,$versionOne]}"""
            assertFailsWith<IllegalArgumentException> { catalogue.index() }
        }

    private val at = Instant.parse("2026-06-01T00:00:00Z")
}
