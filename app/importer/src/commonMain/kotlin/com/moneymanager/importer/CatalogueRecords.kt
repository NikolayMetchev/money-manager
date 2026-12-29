package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.EntityRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.PersonIdentifier
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.observationmatcher.nameKey

/** Keep whole catalogues and materialise currencies for setup and other entries as sources mention them. */
internal suspend fun LedgerDatabase.materialiseCatalogueRecords(kind: String) {
    val documents = read.cataloguesQueries.activeCatalogueDocuments().awaitAsList()
    if (documents.isEmpty()) return
    val queries = read.entitiesQueries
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
        val catalogue =
            catalogueJson.decodeFromString<EntityCatalogue>(
                read.filesQueries
                    .originalFile(source)
                    .awaitAsOne()
                    .decodeToString(),
            )
        val existing =
            read.cataloguesQueries
                .catalogueEntries(source)
                .awaitAsList()
                .toSet()
        val writer = ReportedEntityWriter(this, source)
        for ([index, entry] in catalogue.entities.withIndex().filter { it.value.catalogueKind() == kind }) {
            val row = index.toLong()
            if (row in existing || (!entry.isCatalogueCurrency() && !entry.mentioned(names, codes, exact))) continue
            write.ledgerQueries.insertRow(source, 0, row)
            write.ledgerQueries.insertCell(source, 0, row, 0, catalogueJson.encodeToString(entry))
            val record =
                when (val placed = entry.at(Place.Cell(0, index, 0))) {
                    is AssetRecord -> writer.storeAsset(placed)
                    is PersonRecord -> writer.storePerson(placed)
                    is AccountRecord -> requireNotNull(writer.storeAccount(placed))
                }
            write.cataloguesQueries.saveCatalogueEntry(source, row, record)
        }
    }
}

private fun EntityRecord.isCatalogueCurrency(): Boolean =
    this is AssetRecord && kind?.value == AssetKind.CURRENCY && identifiers.any { it.value is AssetIdentifier.CurrencyCode }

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
