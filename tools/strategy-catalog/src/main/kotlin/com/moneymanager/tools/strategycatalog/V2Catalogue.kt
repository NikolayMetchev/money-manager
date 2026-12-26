package com.moneymanager.tools.strategycatalog

import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetKind
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.CatalogueEntry
import com.moneymanager.core.model.CatalogueIndex
import com.moneymanager.core.model.CatalogueKind
import com.moneymanager.core.model.CatalogueLocation
import com.moneymanager.core.model.EntityCatalogue
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.catalogueJson
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.builtInStrategies
import com.moneymanager.cryptodata.BundledCryptoCatalog
import com.moneymanager.domain.model.AssetExportKind
import java.io.File
import java.security.MessageDigest

/** Generate a separate index for the v2 portable artifacts, alongside the old format while both apps exist. */
internal fun generateV2Catalogue(webpageDir: File) {
    val directory = File(webpageDir, "v2-catalogue").apply { mkdirs() }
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
        assetListExport(BundledCryptoCatalog.rows, jdkIsoCurrencies()).assets.map { entry ->
            val currency = entry.kind == AssetExportKind.CURRENCY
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
    for (calendar in strataHolidayCalendars()) {
        val holidays = calendar.holidays.map { it.toString() }
        val weekend = calendar.weekend.sorted().map { it.name }
        val location = CatalogueLocation(calendar.name, calendar.timeZone, holidays, weekend)
        write(location.name, CatalogueKind.LOCATION, catalogueJson.encodeToString(location))
    }
    File(directory, "index.json")
        .writeText(catalogueJson.encodeToString(CatalogueIndex(entries.sortedWith(compareBy({ it.kind }, { it.name })))))
}
