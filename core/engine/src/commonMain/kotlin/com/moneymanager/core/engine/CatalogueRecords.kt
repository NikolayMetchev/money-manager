@file:Suppress("UnusedSymbol") // Kotlin Multiplatform usages are outside the inspection module.

package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EntityCatalogue
import com.moneymanager.core.model.EntityRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.PersonIdentifier
import com.moneymanager.core.model.PersonRecord
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.catalogueJson

/** Keep whole catalogues, but only turn their entries into evidence when another source mentions them. */
internal suspend fun MoneyManagerDatabase.materialiseCatalogueRecords(kind: String) {
    val documents = cataloguesQueries.activeCatalogueDocuments().awaitAsList()
    if (documents.isEmpty()) return
    val queries = entitiesQueries
    val reports =
        queries
            .identityReports(kind)
            .awaitAsList()
            .filterNot { it.catalog }
            .map { it.id }
            .toSet()
    val names =
        queries
            .identityReportNames(kind)
            .awaitAsList()
            .filter { it.entity_record_id in reports }
            .map { it.name_key }
            .toSet()
    val identifiers = queries.identityReportIdentifiers(kind).awaitAsList().filter { it.entity_record_id in reports }
    val codes =
        identifiers
            .filter { it.provider_code || it.identifier_type == "Currency code" || it.identifier_type == "Ticker" }
            .map { it.identifier_value.uppercase() }
            .toSet()
    val exact = identifiers.map { it.identifier_type to it.identifier_value }.toSet()
    for (document in documents) {
        val source = document.source_id
        val catalogue = catalogueJson.decodeFromString<EntityCatalogue>(filesQueries.originalFile(source).awaitAsOne().decodeToString())
        val existing = cataloguesQueries.catalogueEntries(source).awaitAsList().toSet()
        val writer = ReportedEntityWriter(this, source)
        for ([index, entry] in catalogue.entities.withIndex().filter { it.value.catalogueKind() == kind }) {
            if (index.toLong() in existing || !entry.mentioned(names, codes, exact)) continue
            val row = index.toLong()
            ledgerQueries.insertRow(source, 0, row)
            ledgerQueries.insertCell(source, 0, row, 0, catalogueJson.encodeToString(entry))
            val record =
                when (val placed = entry.at(Place.Cell(0, index, 0))) {
                    is AssetRecord -> writer.storeAsset(placed)
                    is PersonRecord -> writer.storePerson(placed)
                    is AccountRecord -> requireNotNull(writer.storeAccount(placed))
                }
            cataloguesQueries.saveCatalogueEntry(source, row, record)
        }
    }
}

private fun EntityRecord.mentioned(
    names: Set<String>,
    codes: Set<String>,
    exact: Set<Pair<String, String>>,
): Boolean =
    this.names.any { nameKey(it.value) in names } ||
        identifiers.any {
            val identifier =
                when (val value = it.value) {
                    is AccountIdentifier -> value.reportedIdentifier()
                    is AssetIdentifier -> value.reportedIdentifier()
                    is PersonIdentifier -> value.reportedIdentifier()
                }
            val publicOrProvider = identifier.isPublicCode() || identifier.providerCode
            identifier.type to identifier.value in exact || (publicOrProvider && identifier.value.uppercase() in codes)
        }

private fun EntityRecord.catalogueKind(): String =
    when (this) {
        is AssetRecord -> "ASSET"
        is AccountRecord -> "ACCOUNT"
        is PersonRecord -> "PERSON"
    }

private fun EntityRecord.at(place: Place): EntityRecord =
    when (this) {
        is AssetRecord -> {
            copy(
                names = names.map { Fact(it.value, listOf(place)) },
                identifiers = identifiers.map { Fact(it.value, listOf(place)) },
                kind = kind?.let { Fact(it.value, listOf(place)) },
                decimals = decimals?.let { Fact(it.value, listOf(place)) },
            )
        }

        is PersonRecord -> {
            personAt(place)
        }

        is AccountRecord -> {
            copy(
                names = names.map { Fact(it.value, listOf(place)) },
                identifiers = identifiers.map { Fact(it.value, listOf(place)) },
                owners = owners.map { Fact(it.value.personAt(place), listOf(place)) },
                through = through.map { Fact(it.value, listOf(place)) },
            )
        }
    }

private fun PersonRecord.personAt(place: Place): PersonRecord =
    copy(
        names = names.map { Fact(it.value, listOf(place)) },
        identifiers = identifiers.map { Fact(it.value, listOf(place)) },
    )
