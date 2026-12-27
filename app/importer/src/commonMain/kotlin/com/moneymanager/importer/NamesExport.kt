package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.PersonIdentifier
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.observationmatcher.nameKey

/** What a names file holds, said before it is saved: it has the names of people and their account numbers. */
data class NamesExport(
    val json: String,
    val people: Int,
    val accountIdentifiers: Int,
)

/**
 * Every account, person and asset of this database as a [EntityCatalogue]: names, identifiers, owners and the patterns of
 * money going through, with no transactions, decisions or ids. A merged entity is one entry with the names of both.
 */
suspend fun LedgerDatabase.exportNames(name: String): NamesExport {
    require(name.isNotBlank())
    val reader = EntityReader(this)
    val people = reader.entities("PERSON").map { reader.person(it) }
    val accounts = reader.entities("ACCOUNT").map { reader.account(it) }
    val assets = reader.entities("ASSET").map { reader.asset(it) }
    val catalogue =
        EntityCatalogue(
            name.trim(),
            assets = assets.filter { it.names.isNotEmpty() || it.identifiers.isNotEmpty() },
            people = people.filter { it.names.isNotEmpty() || it.identifiers.isNotEmpty() },
            accounts = accounts.filter { it.names.isNotEmpty() || it.identifiers.isNotEmpty() },
        )
    return NamesExport(
        catalogueJson.encodeToString(catalogue),
        catalogue.people.size + catalogue.accounts.sumOf { it.owners.size },
        catalogue.accounts.sumOf { account -> account.identifiers.count { it.value !is AccountIdentifier.Other } },
    )
}

private class EntityReader(
    private val database: LedgerDatabase,
) {
    private val queries = database.read.entitiesQueries
    private var merges: Map<Long, Long> = emptyMap()
    private val identifierTypes = mutableMapOf<String, Map<Long, String>>()

    private suspend fun types(kind: String): Map<Long, String> =
        identifierTypes.getOrPut(kind) { queries.entityIdentifierTypes(kind).awaitAsList().associate { it.id to it.name } }

    /** Each entity that nothing was merged into, with the entities merged into it. */
    suspend fun entities(kind: String): List<List<Long>> {
        merges = queries.activeMerges().awaitAsList().associate { it.entity_id to it.into_entity_id }
        return queries
            .entitiesOfKind(kind)
            .awaitAsList()
            .map { it.id }
            .groupBy { survivor(it) }
            .map { [survivor, members] -> listOf(survivor) + members.filter { it != survivor } }
    }

    private fun survivor(entity: Long): Long {
        var current = entity
        val seen = mutableSetOf(current)
        while (true) {
            val next = merges[current] ?: return current
            if (!seen.add(next)) return current
            current = next
        }
    }

    // Only what sources and people said: the name an entity is shown by is worked out from them, and may be its owner's.
    private suspend fun names(group: List<Long>): List<Fact<String>> {
        val said = group.flatMap { entity -> queries.namesOf(entity).awaitAsList().map { it.name } }
        return said.distinctBy { nameKey(it) }.map { Fact(it) }
    }

    private suspend fun identifiers(
        kind: String,
        group: List<Long>,
    ): List<Triple<String, String, Boolean>> {
        val types = types(kind)
        return group
            .flatMap { entity ->
                queries.identifiersOf(entity).awaitAsList().map {
                    Triple(types.getValue(it.type_id), it.identifier_value, it.shareable == 1L)
                }
            }.distinctBy { it.first.lowercase() to it.second }
    }

    suspend fun person(group: List<Long>): PersonRecord =
        PersonRecord(names(group), identifiers("PERSON", group).map { Fact(PersonIdentifier(it.first, it.second)) })

    suspend fun account(group: List<Long>): AccountRecord {
        val owners =
            group
                .flatMap { entity -> queries.ownersOf(entity).awaitAsList().map { survivor(it.person_id) } }
                .distinct()
                .map { owner -> Fact(person(listOf(owner) + merges.keys.filter { survivor(it) == owner })) }
        val through =
            queries
                .throughPatterns()
                .awaitAsList()
                .filter { it.account_id in group }
                .map { it.pattern }
                .distinct()
                .map { Fact(it) }
        return AccountRecord(
            names(group),
            identifiers("ACCOUNT", group).map { [type, value, shareable] -> Fact(accountIdentifier(type, value, shareable)) },
            owners,
            through,
        )
    }

    suspend fun asset(group: List<Long>): AssetRecord =
        AssetRecord(
            names(group),
            identifiers("ASSET", group).map { [type, value, shareable] ->
                val providerCode =
                    types("ASSET").entries.first { it.value == type }.key.let {
                        database.read.assetsQueries
                            .isProviderCodeType(it)
                            .awaitAsOne()
                    }
                Fact(assetIdentifier(type, value, shareable, providerCode))
            },
        )
}

private fun accountIdentifier(
    type: String,
    value: String,
    shareable: Boolean,
): AccountIdentifier =
    when (type) {
        "IBAN" -> {
            AccountIdentifier.Iban(value)
        }

        "Card last four" -> {
            AccountIdentifier.CardLastFour(value)
        }

        ACCOUNT_NUMBER -> {
            AccountIdentifier.AccountNumber(value.substringBefore(' '), value.substringAfter(' '))
        }

        "Bank account" -> {
            val parts = value.split(' ', limit = BANK_ACCOUNT_PARTS)
            if (parts.size ==
                BANK_ACCOUNT_PARTS
            ) {
                AccountIdentifier.BankAccount(parts[0], parts[1], parts[2])
            } else {
                AccountIdentifier.Other(type, value)
            }
        }

        else -> {
            AccountIdentifier.Other(type, value, shareable)
        }
    }

private fun assetIdentifier(
    type: String,
    value: String,
    shareable: Boolean,
    providerCode: Boolean,
): AssetIdentifier =
    when {
        type == "Currency code" -> AssetIdentifier.CurrencyCode(value)
        type == "Ticker" -> AssetIdentifier.Ticker(value)
        providerCode -> AssetIdentifier.ProviderCode(type, value, shareable)
        else -> AssetIdentifier.Other(type, value)
    }

/** A bank account identifier is stored as its country, bank code and number. */
private const val BANK_ACCOUNT_PARTS = 3
