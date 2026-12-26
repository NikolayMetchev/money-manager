package com.moneymanager.tools.strategycatalog

import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.CatalogueIndex
import com.moneymanager.core.model.CatalogueKind
import com.moneymanager.core.model.CatalogueLocation
import com.moneymanager.core.model.EntityCatalogue
import com.moneymanager.core.model.catalogueJson
import com.moneymanager.core.strategy.StrategyJson
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogueTest {
    @Test
    fun `generated site lists every artifact with its checksum`() {
        val webpageDir = createTempDir()
        try {
            generateCatalogue(webpageDir)
            checkCatalogue(File(webpageDir, "v2-catalogue"))
        } finally {
            webpageDir.deleteRecursively()
        }
    }

    private fun checkCatalogue(directory: File) {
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
    fun `regenerating replaces stale artifacts`() {
        val webpageDir = createTempDir()
        try {
            val siteDir = File(webpageDir, "v2-catalogue").apply { mkdirs() }
            val stale = File(siteDir, "strategy-removed.json").apply { writeText("{}") }
            generateCatalogue(webpageDir)
            assertTrue(!stale.exists(), "stale artifacts from a previous run are cleared")
        } finally {
            webpageDir.deleteRecursively()
        }
    }

    private fun createTempDir(): File =
        File.createTempFile("catalog-site", "").let {
            it.delete()
            it.mkdirs()
            it
        }
}
