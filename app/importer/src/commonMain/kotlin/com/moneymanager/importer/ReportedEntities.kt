package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EntityRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.PersonIdentifier
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.Place
import com.moneymanager.observationmatcher.nameKey
import com.moneymanager.observationmatcher.normalised

data class ReportedIdentifier(
    val type: String,
    val value: String,
    val shareable: Boolean,
    val providerCode: Boolean = false,
)

internal fun AccountIdentifier.reportedIdentifier(): ReportedIdentifier =
    when (val normal = normalised()) {
        is AccountIdentifier.BankAccount -> {
            ReportedIdentifier(
                "Bank account",
                "${normal.country} ${normal.bankCode} ${normal.number}",
                false,
            )
        }

        is AccountIdentifier.Iban -> {
            ReportedIdentifier("IBAN", normal.value, false)
        }

        is AccountIdentifier.CardLastFour -> {
            ReportedIdentifier("Card last four", normal.digits, true)
        }

        is AccountIdentifier.AccountNumber -> {
            ReportedIdentifier(ACCOUNT_NUMBER, "${normal.country} ${normal.number}", true)
        }

        is AccountIdentifier.Other -> {
            ReportedIdentifier(normal.type, normal.value, normal.shareable)
        }
    }

internal fun AssetIdentifier.reportedIdentifier(): ReportedIdentifier =
    when (this) {
        is AssetIdentifier.CurrencyCode -> ReportedIdentifier("Currency code", code.trim().uppercase(), false)
        is AssetIdentifier.Ticker -> ReportedIdentifier("Ticker", value.trim().uppercase(), true)
        is AssetIdentifier.ProviderCode -> ReportedIdentifier(nameKey(type), code.trim(), shareable, providerCode = true)
        is AssetIdentifier.Other -> ReportedIdentifier(nameKey(type), value.trim(), false)
    }

internal fun PersonIdentifier.reportedIdentifier(): ReportedIdentifier = ReportedIdentifier(nameKey(type), value.trim(), false)

/** Raw reports belong to their source. Their inferred entity can be changed without changing the facts. */
internal class ReportedEntityWriter(
    database: MoneyManagerDatabase,
    private val source: Long,
    private val responses: Map<Int, Long> = emptyMap(),
) {
    private val queries = database.entitiesQueries
    private val assets = database.assetsQueries
    private val ledger = database.ledgerQueries
    private val records = mutableMapOf<EntityRecord, Long>()

    suspend fun storeAccount(record: AccountRecord): Long? {
        val hasIdentity = record.names.isNotEmpty() || record.identifiers.isNotEmpty()
        if (!hasIdentity && record.owners.isEmpty() && record.through.isEmpty()) return null
        val key = record.withoutPlaces()
        records[key]?.let { return it }
        queries.insertEntityRecord(source, "ACCOUNT")
        val id = ledger.lastId().awaitAsOne()
        records[key] = id
        storeNames(id, record.names)
        storeIdentifiers(id, "ACCOUNT", record.identifiers.map { Fact(it.value.reportedIdentifier(), it.places) })
        for (owner in record.owners) {
            val person = storePerson(owner.value)
            val fact = newFact(id, owner.places)
            queries.insertOwner(fact, person)
        }
        for (through in record.through.distinctBy { it.value }) {
            require(through.value.isNotBlank())
            val fact = newFact(id, through.places)
            queries.insertThrough(fact, through.value)
        }
        return id
    }

    suspend fun storePerson(record: PersonRecord): Long {
        require(record.names.isNotEmpty() || record.identifiers.isNotEmpty()) { "A person needs a name or an identifier" }
        val key = record.withoutPlaces()
        records[key]?.let { return it }
        queries.insertEntityRecord(source, "PERSON")
        val id = ledger.lastId().awaitAsOne()
        records[key] = id
        storeNames(id, record.names)
        storeIdentifiers(id, "PERSON", record.identifiers.map { Fact(it.value.reportedIdentifier(), it.places) })
        return id
    }

    suspend fun storeAsset(record: AssetRecord): Long {
        require(record.names.isNotEmpty() || record.identifiers.isNotEmpty()) { "An asset needs a name or an identifier" }
        val key = record.withoutPlaces()
        records[key]?.let { return it }
        queries.insertEntityRecord(source, "ASSET")
        val id = ledger.lastId().awaitAsOne()
        records[key] = id
        storeNames(id, record.names)
        storeIdentifiers(id, "ASSET", record.identifiers.map { Fact(it.value.reportedIdentifier(), it.places) })
        record.kind?.let { assets.insertAssetKind(newFact(id, it.places), it.value.name) }
        record.decimals?.let { assets.insertAssetDecimals(newFact(id, it.places), it.value.toLong()) }
        return id
    }

    private suspend fun storeNames(
        id: Long,
        names: List<Fact<String>>,
    ) {
        for (name in names.distinctBy { nameKey(it.value) }) {
            val key = nameKey(name.value)
            require(key.isNotBlank()) { "An entity name cannot be blank" }
            val fact = newFact(id, name.places)
            queries.insertReportedName(fact, key, name.value.trim())
        }
    }

    private suspend fun storeIdentifiers(
        id: Long,
        kind: String,
        identifiers: List<Fact<ReportedIdentifier>>,
    ) {
        for (identifier in identifiers.distinctBy { it.value }) {
            val [type, value, shareable, providerCode] = identifier.value
            require(type.isNotBlank() && value.isNotBlank())
            val existing = queries.identifierType(kind, type).awaitAsOneOrNull()
            val typeId =
                if (existing == null) {
                    queries.insertIdentifierType(kind, type, if (shareable) 1 else 0)
                    val created = queries.identifierType(kind, type).awaitAsOne().id
                    if (providerCode) assets.markProviderCodeType(created)
                    created
                } else {
                    require((existing.shareable == 1L) == shareable) { "Identifier type '$type' has inconsistent sharing rules" }
                    require(assets.isProviderCodeType(existing.id).awaitAsOne() == providerCode) {
                        "Identifier type '$type' has inconsistent code roles"
                    }
                    existing.id
                }
            val fact = newFact(id, identifier.places)
            queries.insertReportedIdentifier(fact, typeId, value)
        }
    }

    private suspend fun newFact(
        record: Long,
        places: List<Place>,
    ): Long {
        queries.insertEntityFact(record)
        val id = ledger.lastId().awaitAsOne()
        for (place in places.distinct()) {
            when (place) {
                is Place.Cell -> queries.factCell(id, source, place.sheet.toLong(), place.row.toLong(), place.column.toLong())
                is Place.JsonPath -> queries.factJsonPath(id, requireNotNull(responses[place.response]), place.path)
            }
        }
        return id
    }
}

private fun PersonRecord.withoutPlaces(): PersonRecord =
    copy(names = names.map { Fact(it.value) }, identifiers = identifiers.map { Fact(it.value) })

private fun AccountRecord.withoutPlaces(): AccountRecord =
    copy(
        names = names.map { Fact(it.value) },
        identifiers = identifiers.map { Fact(it.value) },
        owners = owners.map { Fact(it.value.withoutPlaces()) },
        through = through.map { Fact(it.value) },
    )

private fun AssetRecord.withoutPlaces(): AssetRecord =
    copy(
        names = names.map { Fact(it.value) },
        identifiers = identifiers.map { Fact(it.value) },
        kind = kind?.let { Fact(it.value) },
        decimals = decimals?.let { Fact(it.value) },
    )

internal const val ACCOUNT_NUMBER = "Account number"
