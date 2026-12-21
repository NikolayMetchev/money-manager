@file:Suppress("UnusedSymbol") // Kotlin Multiplatform usages are outside the inspection module.

package com.moneymanager.tools.strategycatalog

import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.CatalogueIndex
import com.moneymanager.core.model.CatalogueKind
import com.moneymanager.core.model.CatalogueLocation
import com.moneymanager.core.model.EntityCatalogue
import com.moneymanager.core.model.catalogueJson
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.database.json.HolidayCalendarExportCodec
import com.moneymanager.database.json.StrategyArtifactCodec
import com.moneymanager.domain.strategy.StrategyFileNaming
import com.moneymanager.domain.strategy.StrategyKind
import com.moneymanager.strategycatalog.CatalogManifestCodec
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class StrategyCatalogToolTest {
    @Test
    fun `every built-in artifact round-trips its codec and matches its file name`() {
        val artifacts = builtInArtifacts()
        assertTrue(artifacts.isNotEmpty())
        for ([key, json] in artifacts) {
            assertEquals(key.name, StrategyArtifactCodec.embeddedName(key.kind, json))
            assertEquals(key, StrategyFileNaming.parse(StrategyFileNaming.fileName(key)) ?: fail("unparseable file name for $key"))
        }
    }

    @Test
    fun `generated site lists every artifact with its canonical hash`() {
        val webpageDir = createTempDir()
        try {
            generateCatalogSite(webpageDir)
            generateV2Catalogue(webpageDir)
            checkV2Catalogue(File(webpageDir, "v2-catalogue"))
            val siteDir = File(webpageDir, "strategy-library")
            val manifest = CatalogManifestCodec.decode(File(siteDir, "index.json").readText())

            assertEquals(builtInArtifacts().size, manifest.entries.size, "one manifest entry per built-in")
            for (entry in manifest.entries) {
                val artifact = File(siteDir, entry.fileName)
                assertTrue(artifact.exists(), "${entry.fileName} generated next to index.json")
                assertEquals(
                    StrategyArtifactCodec.canonicalHash(entry.kind, artifact.readText()),
                    entry.contentHash,
                    "${entry.fileName}: manifest hash is the canonical content hash",
                )
                assertEquals(entry.name, StrategyArtifactCodec.embeddedName(entry.kind, artifact.readText()))
            }
        } finally {
            webpageDir.deleteRecursively()
        }
    }

    private fun checkV2Catalogue(directory: File) {
        val index = catalogueJson.decodeFromString<CatalogueIndex>(File(directory, "index.json").readText())
        assertEquals(CatalogueKind.entries.toSet(), index.entries.map { it.kind }.toSet())
        for (entry in index.entries) {
            val text = File(directory, entry.file).readText()
            assertEquals(entry.checksum, MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString())
            when (entry.kind) {
                CatalogueKind.STRATEGY -> {
                    assertEquals(entry.name, StrategyJson.read(text).name)
                }

                CatalogueKind.LOCATION -> {
                    assertEquals(entry.name, catalogueJson.decodeFromString<CatalogueLocation>(text).name)
                }

                CatalogueKind.ASSETS -> {
                    val catalogue = catalogueJson.decodeFromString<EntityCatalogue>(text)
                    assertEquals(entry.name, catalogue.name)
                    assertEquals(
                        2,
                        catalogue.assets.count { asset -> asset.identifiers.any { it.value == AssetIdentifier.Ticker("LUNA") } },
                    )
                }
            }
        }
    }

    @Test
    fun `the catalog covers all built-in kinds`() {
        val kinds = builtInArtifacts().keys.map { it.kind }.toSet()
        assertEquals(
            setOf(
                StrategyKind.CSV,
                StrategyKind.QIF,
                StrategyKind.OFX,
                StrategyKind.XLSX,
                StrategyKind.PDF,
                StrategyKind.SQLITE,
                StrategyKind.API,
                StrategyKind.PASS_THROUGH,
                StrategyKind.ASSET_LIST,
                StrategyKind.HOLIDAY_CALENDAR,
            ),
            kinds,
        )
    }

    @Test
    fun `the catalog publishes every Strata location`() {
        val published =
            builtInArtifacts()
                .filterKeys { it.kind == StrategyKind.HOLIDAY_CALENDAR }
                .map { [key, json] -> key.name to HolidayCalendarExportCodec.decode(json).calendar }
                .toMap()
        assertEquals(strataCalendarIds(), published.keys)
        assertTrue(LocalDate(2021, 4, 5) in published.getValue("GBLO").holidays, "Easter Monday 2021")
    }

    @Test
    fun `every csv and api artifact publishes its rules`() {
        // A built-in decides everything through its rule list, so an artifact without rules would install
        // a strategy that imports differently from the built-in.
        val strategies = builtInArtifacts().filterKeys { it.kind in RULE_KINDS }
        assertTrue(strategies.isNotEmpty())
        for ([key, json] in strategies) {
            assertTrue(Json.parseToJsonElement(json).ruleCount() > 0, "${key.name} publishes no rules")
        }
    }

    // A rule is the one object with an "actions" list, wherever the config nests it.
    private fun JsonElement.ruleCount(): Int =
        when (this) {
            is JsonObject -> (if (get("actions") is JsonArray) 1 else 0) + values.sumOf { it.ruleCount() }
            is JsonArray -> sumOf { it.ruleCount() }
            else -> 0
        }

    @Test
    fun `regenerating replaces stale artifacts`() {
        val webpageDir = createTempDir()
        try {
            val siteDir = File(webpageDir, "strategy-library").apply { mkdirs() }
            val stale = File(siteDir, "Removed.csv.json").apply { writeText("{}") }
            generateCatalogSite(webpageDir)
            assertTrue(!stale.exists(), "stale artifacts from a previous run are cleared")
        } finally {
            webpageDir.deleteRecursively()
        }
    }

    private companion object {
        val RULE_KINDS =
            setOf(
                StrategyKind.CSV,
                StrategyKind.QIF,
                StrategyKind.OFX,
                StrategyKind.XLSX,
                StrategyKind.PDF,
                StrategyKind.SQLITE,
                StrategyKind.API,
            )
    }

    private fun createTempDir(): File =
        File.createTempFile("catalog-site", "").let {
            it.delete()
            it.mkdirs()
            it
        }
}
