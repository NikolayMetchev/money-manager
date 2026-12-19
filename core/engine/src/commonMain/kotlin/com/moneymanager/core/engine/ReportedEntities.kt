package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.EntityRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.PersonIdentifier
import com.moneymanager.core.model.PersonRecord
import com.moneymanager.core.model.Place

internal data class ReportedIdentifier(
    val type: String,
    val value: String,
    val shareable: Boolean,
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

        is AccountIdentifier.Other -> {
            ReportedIdentifier(normal.type, normal.value, normal.shareable)
        }
    }

private fun PersonIdentifier.reportedIdentifier(): ReportedIdentifier = ReportedIdentifier(nameKey(type), value.trim(), false)

/** Raw reports belong to their source. Their inferred entity can be changed without changing the facts. */
internal class ReportedEntityWriter(
    database: MoneyManagerDatabase,
    private val source: Long,
) {
    private val queries = database.entitiesQueries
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
            val [type, value, shareable] = identifier.value
            require(type.isNotBlank() && value.isNotBlank())
            val existing = queries.identifierType(kind, type).awaitAsOneOrNull()
            val typeId =
                if (existing == null) {
                    queries.insertIdentifierType(kind, type, if (shareable) 1 else 0)
                    queries.identifierType(kind, type).awaitAsOne().id
                } else {
                    require((existing.shareable == 1L) == shareable) { "Identifier type '$type' has inconsistent sharing rules" }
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
            require(place is Place.Cell) { "File entity facts must point at file cells" }
            queries.factCell(id, source, place.sheet.toLong(), place.row.toLong(), place.column.toLong())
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
