package com.moneymanager.strategycatalog

import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.strategy.CsvReferenceType
import com.moneymanager.domain.strategy.CsvResolution
import com.moneymanager.domain.strategy.CsvUnresolvedReference
import com.moneymanager.domain.strategy.LocalStrategyEntry
import com.moneymanager.domain.strategy.StrategyKey
import com.moneymanager.domain.strategy.StrategyKind
import com.moneymanager.domain.strategy.StrategyLibrary
import com.moneymanager.domain.strategy.StrategyParseResult
import com.moneymanager.domain.strategy.reportInstalledUpdates
import com.moneymanager.localsettings.LocalSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.decodeURLPart
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StrategyCatalogControllerTest {
    private val version = AppVersion("test")

    /** In-memory [LocalSettings]; no test here exercises the local-directory override. */
    private class InMemoryLocalSettings : LocalSettings {
        private val values = mutableMapOf<String, String>()

        override fun getString(key: String): String? = values[key]

        override fun putString(
            key: String,
            value: String,
        ) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }
    }

    // The library fake hashes by json content ("hash:<json>"), so catalog-vs-local comparison is
    // driven purely by what applyIncoming recorded.
    private class FakeLibrary : StrategyLibrary {
        val installed = mutableMapOf<StrategyKey, String>()
        val applyOrder = mutableListOf<StrategyKey>()
        var parse: (StrategyKey) -> StrategyParseResult = { StrategyParseResult(it, emptyList()) }
        var failOnApply = false
        var failOnKey: StrategyKey? = null

        override suspend fun listLocal(appVersion: AppVersion): List<LocalStrategyEntry> =
            installed.map { [key, json] -> LocalStrategyEntry(key, json, canonicalHash(key, json)) }

        override fun canonicalHash(
            key: StrategyKey,
            json: String,
        ): String = "hash:$json"

        override suspend fun parseIncoming(
            key: StrategyKey,
            json: String,
        ): StrategyParseResult = parse(key)

        override suspend fun applyIncoming(
            key: StrategyKey,
            json: String,
            resolutions: Map<CsvUnresolvedReference, CsvResolution>,
        ) {
            check(!failOnApply && key != failOnKey) { "apply failed" }
            installed[key] = json
            applyOrder += key
        }
    }

    private val monzoKey = StrategyKey(StrategyKind.CSV, "Monzo CSV")
    private val curveKey = StrategyKey(StrategyKind.PASS_THROUGH, "Curve")

    private val currenciesKey = StrategyKey(StrategyKind.ASSET_LIST, "Assets and aliases")
    private val currenciesEntry =
        CatalogEntry("Assets and aliases", StrategyKind.ASSET_LIST, "Assets and aliases.assets.json", "hash:assets-json")

    private fun manifest(extra: List<CatalogEntry> = emptyList()): String =
        CatalogManifestCodec.encode(
            CatalogManifest(
                listOf(
                    CatalogEntry("Monzo CSV", StrategyKind.CSV, "Monzo CSV.csv.json", "hash:monzo-json"),
                    CatalogEntry("Curve", StrategyKind.PASS_THROUGH, "Curve.passthrough.json", "hash:curve-json"),
                ) + extra,
            ),
        )

    private fun controller(
        failWith: HttpStatusCode? = null,
        extra: List<CatalogEntry> = emptyList(),
    ): StrategyCatalogController {
        val engine =
            MockEngine { request ->
                if (failWith != null) return@MockEngine respondError(failWith)
                when (
                    request.url.encodedPath
                        .decodeURLPart()
                        .substringAfterLast('/')
                ) {
                    "index.json" -> respond(manifest(extra))
                    "Monzo CSV.csv.json" -> respond("monzo-json")
                    "Assets and aliases.assets.json" -> respond("assets-json")
                    "Curve.passthrough.json" -> respond("curve-json")
                    else -> respondError(HttpStatusCode.NotFound)
                }
            }
        return StrategyCatalogController(
            remoteSource = StrategyCatalogClient(HttpClient(engine), "https://example.test/site"),
            localDirectorySourceFactory = { error("not exercised") },
            localSettings = InMemoryLocalSettings(),
        )
    }

    @Test
    fun refreshClassifiesInstalledUpdateAvailableAndNotInstalled() =
        runTest {
            val library = FakeLibrary()
            library.installed[monzoKey] = "monzo-json" // same hash as the catalog
            library.installed[curveKey] = "edited-curve-json" // differs from the catalog

            val controller = controller()
            controller.refresh(library, version)

            val state = controller.state.value
            assertNull(state.error)
            assertEquals(
                mapOf(
                    curveKey to CatalogItemStatus.UPDATE_AVAILABLE,
                    monzoKey to CatalogItemStatus.INSTALLED,
                ),
                state.items.associate { it.entry.key to it.status },
            )
        }

    @Test
    fun fetchFailureSurfacesErrorAndKeepsLastGoodItems() =
        runTest {
            val library = FakeLibrary()
            val controller = controller()
            controller.refresh(library, version)
            assertEquals(2, controller.state.value.items.size)

            val failing = controller(failWith = HttpStatusCode.ServiceUnavailable)
            failing.refresh(library, version)
            assertNotNull(failing.state.value.error)
            assertTrue(
                failing.state.value.items
                    .isEmpty(),
                "no prior success on this controller",
            )

            // A failure after a success keeps the previously loaded items.
            var flag = false
            val flaky =
                StrategyCatalogController(
                    remoteSource =
                        StrategyCatalogClient(
                            HttpClient(
                                MockEngine { request ->
                                    if (flag) {
                                        respondError(HttpStatusCode.ServiceUnavailable)
                                    } else {
                                        when (
                                            request.url.encodedPath
                                                .decodeURLPart()
                                                .substringAfterLast('/')
                                        ) {
                                            "index.json" -> respond(manifest())
                                            else -> respondError(HttpStatusCode.NotFound)
                                        }
                                    }
                                },
                            ),
                            "https://example.test/site",
                        ),
                    localDirectorySourceFactory = { error("not exercised") },
                    localSettings = InMemoryLocalSettings(),
                )
            flaky.refresh(library, version)
            assertEquals(2, flaky.state.value.items.size)
            flag = true
            flaky.refresh(library, version)
            assertNotNull(flaky.state.value.error)
            assertEquals(2, flaky.state.value.items.size, "items from the last success are kept")
        }

    @Test
    fun installAppliesArtifactsAndRefreshesToInstalled() =
        runTest {
            val library = FakeLibrary()
            val controller = controller()
            controller.refresh(library, version)

            val installed = controller.install(library, version, setOf(monzoKey, curveKey))

            assertEquals(2, installed)
            assertEquals("monzo-json", library.installed[monzoKey])
            assertEquals("curve-json", library.installed[curveKey])
            assertTrue(
                controller.state.value.items
                    .all { it.status == CatalogItemStatus.INSTALLED },
            )
        }

    @Test
    fun reportsOnlyChangedPreviouslyInstalledStrategies() =
        runTest {
            val library = FakeLibrary()
            val controller = controller()
            val keys = setOf(monzoKey, curveKey)
            val updates = mutableListOf<Set<StrategyKey>>()
            library.installed[monzoKey] = "previous-json"
            controller.refresh(library, version)

            repeat(2) { _ ->
                library.reportInstalledUpdates(version, keys, { updates += it }) {
                    controller.install(library, version, keys)
                }
            }

            assertEquals(listOf(setOf(monzoKey)), updates)
        }

    @Test
    fun installFailurePublishesErrorAndRethrows() =
        runTest {
            val library = FakeLibrary()
            val controller = controller()
            controller.refresh(library, version)

            library.failOnApply = true
            controller.beginBusy()
            assertFailsWith<IllegalStateException> {
                controller.install(library, version, setOf(monzoKey))
            }
            assertNotNull(controller.state.value.error)
            assertEquals(false, controller.state.value.busy)
        }

    @Test
    fun partialInstallFailureStillRefreshesAppliedEntries() =
        runTest {
            val library = FakeLibrary()
            val controller = controller()
            controller.refresh(library, version)

            // Curve applies (sorts first); Monzo fails. The refresh must still surface Curve as
            // installed, with the failure republished on top of the fresh state.
            library.failOnKey = monzoKey
            assertFailsWith<IllegalStateException> {
                controller.install(library, version, setOf(monzoKey, curveKey))
            }
            val state = controller.state.value
            assertNotNull(state.error)
            assertEquals(
                CatalogItemStatus.INSTALLED,
                state.items.first { it.entry.key == curveKey }.status,
                "the entry applied before the failure shows as installed",
            )
            assertEquals(CatalogItemStatus.NOT_INSTALLED, state.items.first { it.entry.key == monzoKey }.status)
        }

    @Test
    fun previewInstallReportsParseResultsPerKey() =
        runTest {
            val library = FakeLibrary()
            val controller = controller()
            controller.refresh(library, version)

            val previews = controller.previewInstall(library, setOf(monzoKey))
            assertEquals(listOf(monzoKey), previews.map { it.key })
        }

    @Test
    fun aCurrencyTheSelectedCurrencyListAddsIsResolvedAndInstalledFirst() =
        runTest {
            val gbp = CsvUnresolvedReference(CsvReferenceType.CURRENCY, "GBP", null)
            val xyz = CsvUnresolvedReference(CsvReferenceType.CURRENCY, "XYZ", null)
            val library = FakeLibrary()
            library.parse = { key ->
                when (key) {
                    monzoKey -> StrategyParseResult(key, listOf(gbp, xyz))
                    currenciesKey -> StrategyParseResult(key, emptyList(), provides = mapOf(CsvReferenceType.CURRENCY to setOf("GBP")))
                    else -> StrategyParseResult(key, emptyList())
                }
            }
            val controller = controller(extra = listOf(currenciesEntry))
            controller.refresh(library, version)

            assertEquals(
                listOf(gbp, xyz),
                controller.previewInstall(library, setOf(monzoKey)).single().unresolvedReferences,
                "without the asset list, GBP is unresolved",
            )
            val withList =
                controller
                    .previewInstall(
                        library,
                        setOf(monzoKey, currenciesKey),
                    ).associate { it.key to it.unresolvedReferences }
            assertEquals(listOf(xyz), withList[monzoKey], "the list adds GBP, not XYZ")

            controller.install(library, version, setOf(monzoKey, currenciesKey))
            assertEquals(currenciesKey, library.applyOrder.first(), "the asset list installs before the strategy naming GBP")
        }
}
