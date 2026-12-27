package com.moneymanager.tools.strategycatalog

import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.CatalogueEntry
import com.moneymanager.domain.model.CatalogueIndex
import com.moneymanager.domain.model.CatalogueKind
import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.tools.cryptodataset.bundledCryptoRows
import java.io.File
import java.security.MessageDigest

/** Writes the catalogue into `strategy-library` under [webpageDir], replacing what was there. */
internal fun generateCatalogue(webpageDir: File) {
    val directory = File(webpageDir, "strategy-library")
    directory.deleteRecursively()
    directory.mkdirs()
    val entries = mutableListOf<CatalogueEntry>()

    fun write(
        name: String,
        kind: CatalogueKind,
        text: String,
    ) {
        val checksum = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString()
        val file = "${kind.name.lowercase()}-$checksum.json"
        File(directory, file).writeText(text)
        entries += CatalogueEntry(name, kind, file, checksum)
    }
    for (strategy in builtInStrategies) write(strategy.name, CatalogueKind.STRATEGY, StrategyJson.write(strategy))
    val assets =
        assetListExport(bundledCryptoRows, jdkIsoCurrencies()).map { entry ->
            val currency = entry.kind == AssetKind.CURRENCY
            val code = if (currency) AssetIdentifier.CurrencyCode(entry.code) else AssetIdentifier.Ticker(entry.code)
            val aliases = entry.aliases.filterNot { entry.code == "LUNA" && it == "LUNC" }.sorted()
            val codes = aliases.filter { alias -> alias.matches(Regex("[A-Z0-9.]+")) }.map { Fact(AssetIdentifier.Ticker(it)) }
            val coinKey = if (currency) emptyList() else listOf(Fact(AssetIdentifier.Other("Catalogue coin code", entry.code)))
            AssetRecord(
                names = (listOf(entry.name) + aliases).map { Fact(it) },
                identifiers = listOf(Fact(code)) + codes + coinKey,
                kind = Fact(if (currency) AssetKind.CURRENCY else AssetKind.CRYPTO),
                decimals = entry.fractionDigits?.let { Fact(it) },
            )
        }
    val classic =
        AssetRecord(
            names = listOf(Fact("Terra Luna Classic")),
            identifiers =
                listOf(
                    Fact(AssetIdentifier.Ticker("LUNC")),
                    Fact(AssetIdentifier.Ticker("LUNA")),
                    Fact(AssetIdentifier.Other("Catalogue coin code", "LUNC")),
                ),
            kind = Fact(AssetKind.CRYPTO),
        )
    val catalogue = EntityCatalogue("Assets", assets + classic)
    write(catalogue.name, CatalogueKind.ASSETS, catalogueJson.encodeToString(catalogue))
    for (location in strataCatalogueLocations()) {
        write(location.name, CatalogueKind.LOCATION, catalogueJson.encodeToString(location))
    }
    File(directory, "index.json")
        .writeText(catalogueJson.encodeToString(CatalogueIndex(entries.sortedWith(compareBy({ it.kind }, { it.name })))))
}
