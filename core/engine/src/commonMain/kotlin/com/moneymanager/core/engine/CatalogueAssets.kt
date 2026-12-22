package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.AssetCatalogue
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.catalogueJson

/** Keep whole catalogues, but only turn their entries into evidence when another source mentions them. */
internal suspend fun MoneyManagerDatabase.materialiseCatalogueAssets() {
    val documents = assetsQueries.activeCatalogueDocuments().awaitAsList()
    if (documents.isEmpty()) return
    val queries = entitiesQueries
    val reports =
        queries
            .identityReports("ASSET")
            .awaitAsList()
            .filterNot { it.catalog }
            .map { it.id }
            .toSet()
    val names =
        queries
            .identityReportNames("ASSET")
            .awaitAsList()
            .filter { it.entity_record_id in reports }
            .map { it.name_key }
            .toSet()
    val identifiers = queries.identityReportIdentifiers("ASSET").awaitAsList().filter { it.entity_record_id in reports }
    val codes =
        identifiers
            .filter { it.provider_code || it.identifier_type == "Currency code" || it.identifier_type == "Ticker" }
            .map { it.identifier_value.uppercase() }
            .toSet()
    val exact = identifiers.map { it.identifier_type to it.identifier_value }.toSet()
    for (document in documents) {
        val source = document.source_id
        val catalogue = catalogueJson.decodeFromString<AssetCatalogue>(filesQueries.originalFile(source).awaitAsOne().decodeToString())
        val existing = assetsQueries.catalogueEntries(source).awaitAsList().toSet()
        val writer = ReportedEntityWriter(this, source)
        for ([index, entry] in catalogue.assets.withIndex()) {
            if (index.toLong() in existing || !entry.mentioned(names, codes, exact)) continue
            val row = index.toLong()
            ledgerQueries.insertRow(source, 0, row)
            ledgerQueries.insertCell(source, 0, row, 0, catalogueJson.encodeToString(entry))
            val record = writer.storeAsset(entry.at(Place.Cell(0, index, 0)))
            assetsQueries.saveCatalogueEntry(source, row, record)
        }
    }
}

private fun AssetRecord.mentioned(
    names: Set<String>,
    codes: Set<String>,
    exact: Set<Pair<String, String>>,
): Boolean =
    this.names.any { nameKey(it.value) in names } ||
        identifiers.any {
            val identifier = it.value.reportedIdentifier()
            val publicOrProvider = identifier.isPublicCode() || identifier.providerCode
            identifier.type to identifier.value in exact || (publicOrProvider && identifier.value.uppercase() in codes)
        }

private fun AssetRecord.at(place: Place): AssetRecord =
    copy(
        names = names.map { Fact(it.value, listOf(place)) },
        identifiers = identifiers.map { Fact(it.value, listOf(place)) },
        kind = kind?.let { Fact(it.value, listOf(place)) },
        decimals = decimals?.let { Fact(it.value, listOf(place)) },
    )
