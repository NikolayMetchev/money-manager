package com.moneymanager.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A portable list of entities and their names and identifiers, with no transactions or database ids. */
@Serializable
data class EntityCatalogue(
    val name: String,
    val assets: List<AssetRecord> = emptyList(),
    val people: List<PersonRecord> = emptyList(),
    val accounts: List<AccountRecord> = emptyList(),
) {
    val entities: List<EntityRecord> get() = assets + people + accounts
}

@Serializable
data class CatalogueLocation(
    val name: String,
    val timeZone: String,
    val holidays: List<String>,
    /** The days of the week on which the place rests, such as `SATURDAY`. */
    val weekendDays: List<String>,
)

@Serializable
enum class CatalogueKind { STRATEGY, ASSETS, LOCATION }

@Serializable
data class CatalogueEntry(
    val name: String,
    val kind: CatalogueKind,
    val file: String,
    val checksum: String,
)

@Serializable
data class CatalogueIndex(
    val entries: List<CatalogueEntry>,
)

/** Portable catalogue JSON, including identifier types that carry a domain field called type. */
val catalogueJson =
    Json {
        classDiscriminator = "kindOfValue"
        prettyPrint = true
    }
