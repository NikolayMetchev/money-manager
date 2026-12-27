package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.database.survivorOf
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.PersonIdentifier
import com.moneymanager.observationmatcher.LEDGER_DECIMALS
import com.moneymanager.observationmatcher.nameKey
import com.moneymanager.regex.compileRegex

/** What an entity is. Each kind has its own table, so a leg can only point at an account and an asset. */
enum class EntityKind { ACCOUNT, PERSON, ASSET }

/** Something a person says about an entity, which a file could have said too. So it is kept as a source. */
sealed interface TypedFact {
    data class Name(
        val name: String,
    ) : TypedFact

    data class AccountId(
        val identifier: AccountIdentifier,
    ) : TypedFact

    data class PersonId(
        val identifier: PersonIdentifier,
    ) : TypedFact

    data class AssetId(
        val identifier: AssetIdentifier,
    ) : TypedFact

    /** The person owns the account. */
    data class Owner(
        val person: Long,
    ) : TypedFact

    /** Somebody who isn't known yet owns the account: the person is created with it. */
    data class NewOwner(
        val name: String,
    ) : TypedFact

    /** How the account's statements write a payment going through it, such as `PAYPAL \*(.+)`. */
    data class Through(
        val pattern: String,
    ) : TypedFact

    /** What kind of asset it is, over what the sources say. */
    data class Kind(
        val kind: AssetKind,
    ) : TypedFact

    /** How many decimals an amount of the asset is written with, over what the sources say. */
    data class Decimals(
        val decimals: Int,
    ) : TypedFact
}

/**
 * Creates an entity that no source names yet, with what is known about it, as one change. What the person typed says
 * outright which entity it is.
 */
suspend fun MoneyManagerDatabase.createEntity(
    kind: EntityKind,
    name: String,
    at: ChangeStamp,
    facts: List<TypedFact> = emptyList(),
    settings: List<Setting> = emptyList(),
): Long =
    entityEdit(at) { change ->
        val id = insertTypedEntity(kind, name, change)
        typeFacts(id, kind, listOf(TypedFact.Name(name.trim())) + withNewOwners(facts, change, at), change, at)
        for (setting in settings) writeSetting(id, kind, setting, change, at)
        id
    }

private suspend fun MoneyManagerDatabase.insertTypedEntity(
    kind: EntityKind,
    name: String,
    change: Long,
): Long {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "An entity name is required" }
    this.entitiesQueries.insertEntity(kind.name, trimmed)
    val id = this.ledgerQueries.lastId().awaitAsOne()
    when (kind) {
        EntityKind.ACCOUNT -> {
            this.entitiesQueries.insertAccount(id)
        }

        EntityKind.PERSON -> {
            this.entitiesQueries.insertPerson(id)
        }

        EntityKind.ASSET -> {
            this.assetsQueries.insertAsset(id, trimmed)
            this.entitiesQueries.addEntityHistory(change, id, "ADDED", "SHOWN_SYMBOL", "Symbol", trimmed)
        }
    }
    this.entitiesQueries.addNameHistory(change, id, "ADDED", trimmed)
    return id
}

/** Creates the people that the facts name as new owners, and says them as owners. */
private suspend fun MoneyManagerDatabase.withNewOwners(
    facts: List<TypedFact>,
    change: Long,
    at: ChangeStamp,
): List<TypedFact> =
    facts.map { fact ->
        if (fact !is TypedFact.NewOwner) return@map fact
        val person = insertTypedEntity(EntityKind.PERSON, fact.name, change)
        typeFacts(person, EntityKind.PERSON, listOf(TypedFact.Name(fact.name.trim())), change, at)
        TypedFact.Owner(person)
    }

/** Saves the names and identifiers that the entity has now as typed, as editing it confirms it. */
internal suspend fun MoneyManagerDatabase.confirmEntity(
    entity: Long,
    change: Long,
    at: ChangeStamp,
) = typeFacts(entity, kindOf(entity), confirmed(entity), change, at)

/**
 * Adds what a person typed about an entity. Editing an entity confirms it: the names and identifiers it has are saved as
 * typed beside what the files say, so it stays if its files are removed. Saying something again that was refused before
 * withdraws the refusal.
 */
suspend fun MoneyManagerDatabase.addEntityFacts(
    entity: Long,
    facts: List<TypedFact>,
    at: ChangeStamp,
) {
    require(facts.isNotEmpty()) { "Nothing to add" }
    entityEdit(at) { change ->
        val kind = kindOf(entity)
        val said = withNewOwners(facts, change, at)
        for (fact in said) withdrawRefusal(entity, kind, fact, change)
        typeFacts(entity, kind, confirmed(entity) + said, change, at)
    }
}

/**
 * Takes away a name, an identifier or an owner. What a person typed is deleted. What a source says is refused, as
 * deleting it would only bring it back at the next import.
 */
suspend fun MoneyManagerDatabase.removeEntityFact(
    entity: Long,
    fact: TypedFact,
    at: ChangeStamp,
) {
    entityEdit(at) { change ->
        val kind = kindOf(entity)
        typeFacts(entity, kind, confirmed(entity), change, at)
        val queries = this.entitiesQueries
        when (fact) {
            is TypedFact.Name -> {
                val key = nameKey(fact.name)
                val typed = queries.typedNameFacts(entity, key).awaitAsList()
                typed.forEach { queries.deleteEntityFact(it) }
                if (queries.nameSaidBySources(entity, key).awaitAsOne() > 0) {
                    refuse(change) { this.decisionsQueries.refuseEntityName(it, entity, key) }
                } else if (typed.isNotEmpty()) {
                    queries.addEntityHistory(change, entity, "REMOVED", "NAME", "Name", fact.name.trim())
                }
            }

            is TypedFact.Owner -> {
                val typed = queries.typedOwnerFacts(entity, fact.person).awaitAsList()
                typed.forEach { queries.deleteEntityFact(it) }
                if (queries.ownerSaidBySources(entity, fact.person).awaitAsOne() > 0) {
                    refuse(change) { this.decisionsQueries.refuseAccountOwner(it, entity, fact.person) }
                } else if (typed.isNotEmpty()) {
                    queries.addEntityHistory(change, entity, "REMOVED", "OWNER", "Owner", fact.person.toString())
                }
            }

            is TypedFact.Through -> {
                val typed = queries.typedThroughFacts(entity, fact.pattern).awaitAsList()
                typed.forEach { queries.deleteEntityFact(it) }
                if (queries.throughSaidBySources(entity, fact.pattern).awaitAsOne() > 0) {
                    refuse(change) { this.decisionsQueries.refuseAccountThrough(it, entity, fact.pattern) }
                } else if (typed.isNotEmpty()) {
                    queries.addEntityHistory(change, entity, "REMOVED", "THROUGH", THROUGH_LABEL, fact.pattern)
                }
            }

            is TypedFact.NewOwner -> {
                error("A new owner can only be added")
            }

            is TypedFact.Kind, is TypedFact.Decimals -> {
                error("A kind and decimals are changed by choosing others")
            }

            else -> {
                val identifier = fact.reportedIdentifier()
                val type = identifierTypeId(kind, identifier)
                val typed = queries.typedIdentifierFacts(entity, type, identifier.value).awaitAsList()
                typed.forEach { queries.deleteEntityFact(it) }
                if (queries.identifierSaidBySources(entity, type, identifier.value).awaitAsOne() > 0) {
                    refuse(change) { this.decisionsQueries.refuseEntityIdentifier(it, entity, type, identifier.value) }
                } else if (typed.isNotEmpty()) {
                    queries.addEntityHistory(change, entity, "REMOVED", "IDENTIFIER", identifier.type, identifier.value)
                }
            }
        }
    }
}

/** Renaming keeps the old names, so the next file that uses one still finds it. The new one is chosen to be shown. */
suspend fun MoneyManagerDatabase.renameEntity(
    entity: Long,
    name: String,
    at: ChangeStamp,
): Boolean {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "An entity name is required" }
    if (this.entitiesQueries.entityName(entity).awaitAsOne() == trimmed) return false
    entityEdit(at) { change ->
        val kind = kindOf(entity)
        withdrawRefusal(entity, kind, TypedFact.Name(trimmed), change)
        typeFacts(entity, kind, confirmed(entity) + TypedFact.Name(trimmed), change, at)
        entityDecision(change) { this.decisionsQueries.chooseEntityName(it, entity, nameKey(trimmed)) }
    }
    return true
}

/**
 * Shows the asset after an amount by one of its identifiers, or one of an asset merged into it. The symbol a person chose holds
 * as long as the asset has it.
 */
suspend fun MoneyManagerDatabase.chooseSymbol(
    asset: Long,
    type: String,
    value: String,
    at: ChangeStamp,
) {
    val merges = entitiesQueries.activeMerges().awaitAsList().associate { it.entity_id to it.into_entity_id }
    val target = survivorOf(asset, merges)
    require(kindOf(target) == EntityKind.ASSET) { "Only an asset has a symbol" }
    val stored = entitiesQueries.identifierType(EntityKind.ASSET.name, type).awaitAsOneOrNull()
    val typeId = requireNotNull(stored) { "No identifier $type" }.id
    val has =
        (listOf(target) + merges.keys.filter { survivorOf(it, merges) == target }).any { one ->
            entitiesQueries.identifiersOf(one).awaitAsList().any { it.type_id == typeId && it.identifier_value == value }
        }
    require(has) { "It has no $type $value" }
    if (assetsQueries.chosenSymbol(target).awaitAsOneOrNull() == value) return
    entityEdit(at) { change ->
        typeFacts(target, EntityKind.ASSET, confirmed(target) + SavedIdentifier(typeId, value), change, at)
        entityDecision(change) { this.decisionsQueries.chooseAssetSymbol(it, target, typeId, value) }
    }
}

/** Any name the pattern matches, whole, means this entity. If two patterns fit one name, a person is asked. */
suspend fun MoneyManagerDatabase.setEntityPattern(
    entity: Long,
    pattern: String,
    at: ChangeStamp,
): Long {
    require(pattern.isNotBlank()) { "A pattern is required" }
    compileRegex(pattern)
    return entityEdit(at) { change -> entityDecision(change) { this.decisionsQueries.setEntityPattern(it, entity, pattern) } }
}

/** In the files of this institution, this name means this entity. */
suspend fun MoneyManagerDatabase.setInstitutionName(
    entity: Long,
    institution: String,
    name: String,
    at: ChangeStamp,
): Long {
    require(institution.isNotBlank() && name.isNotBlank()) { "An institution and a name are required" }
    return entityEdit(at) { change ->
        entityDecision(change) { this.decisionsQueries.setInstitutionName(it, entity, institution.trim(), nameKey(name)) }
    }
}

/**
 * Deletes an entity that only a person describes and nothing needs. What they typed and decided about it goes too, and
 * stays in its history. Otherwise it can be merged.
 */
suspend fun MoneyManagerDatabase.deleteEntity(
    entity: Long,
    at: ChangeStamp,
) {
    settleWaiting()
    entityEdit(at) { change ->
        val queries = this.entitiesQueries
        val name = queries.entityName(entity).awaitAsOne()
        require(queries.sourceRecordsAbout(entity).awaitAsOne() == 0L) { "A source describes $name, so it can only be merged" }
        require(queries.entityUses(entity).awaitAsOne() == 0L) { "$name is still used, so it can only be merged" }
        for (decision in this.decisionsQueries.decisionsAboutEntity(entity).awaitAsList()) {
            if (this.decisionsQueries.decisionInForce(decision).awaitAsOne()) {
                this.decisionsQueries.withdrawDecision(decision, change)
                entityDecisionHistory(decision, change, "REMOVED")
            }
            this.decisionsQueries.deleteDecision(decision)
        }
        removeFeeAccountLinks(entity, change)
        for (record in queries.typedRecordsOf(entity).awaitAsList()) queries.removeEntityRecord(record)
        // Its names and identifiers go before it does.
        keepFactHistory(change)
        queries.addNameHistory(change, entity, "REMOVED", name)
        queries.deleteEntity(entity)
    }
}

/** Every change to an entity is one change, after which records and transactions are worked out again. */
internal suspend fun <T> MoneyManagerDatabase.entityEdit(
    at: ChangeStamp,
    write: suspend (Long) -> T,
): T =
    this.transactionWithResult {
        val change = this@entityEdit.newChange(at)
        val result = write(change)
        refreshAccountRecognition(change)
        refreshAssetRecognition(change)
        settle(change)
        result
    }

/** A decision about entities, with what it says written to their history. */
internal suspend fun MoneyManagerDatabase.entityDecision(
    change: Long,
    write: suspend (Long) -> Unit,
): Long {
    this.decisionsQueries.insertDecision(change)
    val decision = this.ledgerQueries.lastId().awaitAsOne()
    write(decision)
    entityDecisionHistory(decision, change, "ADDED")
    return decision
}

internal suspend fun MoneyManagerDatabase.entityDecisionHistory(
    decision: Long,
    change: Long,
    action: String,
) {
    for (fact in this.decisionsQueries.entityDecisionFacts(decision).awaitAsList()) {
        this.entitiesQueries.addEntityHistory(change, fact.entity_id, action, fact.fact, fact.label, fact.value_)
    }
}

private suspend fun MoneyManagerDatabase.refuse(
    change: Long,
    write: suspend (Long) -> Unit,
) {
    entityDecision(change, write)
}

internal suspend fun MoneyManagerDatabase.kindOf(entity: Long): EntityKind =
    EntityKind.valueOf(this.entitiesQueries.entityKind(entity).awaitAsOne())

/** The names and identifiers that the entity has now, which an edit saves as typed. Of a fee account, the name the app gave it. */
private suspend fun MoneyManagerDatabase.confirmed(entity: Long): List<TypedFact> {
    val queries = this.entitiesQueries
    val names =
        queries
            .namesOf(entity)
            .awaitAsList()
            .distinctBy { it.name_key }
            .map { TypedFact.Name(it.name) }
            .ifEmpty { queries.givenFeeAccountName(entity).awaitAsList().map { TypedFact.Name(it) } }
    val identifiers =
        queries.identifiersOf(entity).awaitAsList().distinctBy { it.type_id to it.identifier_value }.map {
            SavedIdentifier(it.type_id, it.identifier_value)
        }
    return names + identifiers
}

/** Stores the facts as one typed record for the entity, in a source of their own, leaving out what is typed already. */
private suspend fun MoneyManagerDatabase.typeFacts(
    entity: Long,
    kind: EntityKind,
    facts: List<TypedFact>,
    change: Long,
    at: ChangeStamp,
) {
    val queries = this.entitiesQueries
    val fresh = facts.filterNot { alreadyTyped(entity, kind, it) }.distinct()
    if (fresh.isEmpty()) return
    require(fresh.count { it is TypedFact.Kind } <= 1 && fresh.count { it is TypedFact.Decimals } <= 1) {
        "An asset has one kind and one number of decimals"
    }
    val source = this.newTypedSource(change, at)
    queries.insertEntityRecord(source, kind.name)
    val record = this.ledgerQueries.lastId().awaitAsOne()
    queries.insertTypedRecord(record, entity)
    for (fact in fresh) {
        queries.insertEntityFact(record)
        val id = this.ledgerQueries.lastId().awaitAsOne()
        when (fact) {
            is TypedFact.Name -> {
                val key = nameKey(fact.name)
                require(key.isNotBlank()) { "An entity name cannot be blank" }
                queries.insertReportedName(id, key, fact.name.trim())
            }

            is TypedFact.Owner -> {
                require(kind == EntityKind.ACCOUNT) { "Only an account has owners" }
                queries.insertOwner(id, typedPersonRecord(source, fact.person))
            }

            is TypedFact.Through -> {
                require(kind == EntityKind.ACCOUNT && fact.pattern.isNotBlank()) { "Only an account has a way to go through it" }
                compileRegex(fact.pattern)
                queries.insertThrough(id, fact.pattern)
                queries.addEntityHistory(change, entity, "ADDED", "THROUGH", THROUGH_LABEL, fact.pattern)
                queries.linkEntityHistorySource(ledgerQueries.lastId().awaitAsOne(), source)
            }

            is TypedFact.NewOwner -> {
                error("A new owner is made a person first")
            }

            is TypedFact.Kind -> {
                require(kind == EntityKind.ASSET) { "Only an asset has a kind" }
                assetsQueries.insertAssetKind(id, fact.kind.name)
            }

            is TypedFact.Decimals -> {
                require(kind == EntityKind.ASSET && fact.decimals in 0..LEDGER_DECIMALS) { "An asset has 0 to 18 decimals" }
                assetsQueries.insertAssetDecimals(id, fact.decimals.toLong())
            }

            is SavedIdentifier -> {
                queries.insertReportedIdentifier(id, fact.type, fact.value)
            }

            else -> {
                val identifier = fact.reportedIdentifier()
                queries.insertReportedIdentifier(id, identifierTypeId(kind, identifier), identifier.value)
            }
        }
    }
}

private suspend fun MoneyManagerDatabase.alreadyTyped(
    entity: Long,
    kind: EntityKind,
    fact: TypedFact,
): Boolean {
    val queries = this.entitiesQueries
    return when (fact) {
        is TypedFact.Name -> {
            queries.typedNameFacts(entity, nameKey(fact.name)).awaitAsList().isNotEmpty()
        }

        is TypedFact.Owner -> {
            queries.typedOwnerFacts(entity, fact.person).awaitAsList().isNotEmpty()
        }

        is TypedFact.Through -> {
            queries.typedThroughFacts(entity, fact.pattern).awaitAsList().isNotEmpty()
        }

        is TypedFact.NewOwner -> {
            false
        }

        is TypedFact.Kind -> {
            assetsQueries.typedKind(entity).awaitAsOneOrNull() == fact.kind.name
        }

        is TypedFact.Decimals -> {
            assetsQueries.typedDecimals(entity).awaitAsOneOrNull() == fact.decimals.toLong()
        }

        is SavedIdentifier -> {
            queries.typedIdentifierFacts(entity, fact.type, fact.value).awaitAsList().isNotEmpty()
        }

        else -> {
            val identifier = fact.reportedIdentifier()
            queries.typedIdentifierFacts(entity, identifierTypeId(kind, identifier), identifier.value).awaitAsList().isNotEmpty()
        }
    }
}

/** A typed owner points at a typed record of that person, so nothing has to be worked out. */
private suspend fun MoneyManagerDatabase.typedPersonRecord(
    source: Long,
    person: Long,
): Long {
    require(kindOf(person) == EntityKind.PERSON) { "An owner must be a person" }
    return typedRecord(source, person, EntityKind.PERSON)
}

/** An entity record of the source that a person typed as being the entity, by its name. */
internal suspend fun MoneyManagerDatabase.typedRecord(
    source: Long,
    entity: Long,
    kind: EntityKind,
): Long {
    require(kindOf(entity) == kind) { "Not a ${kind.name.lowercase()}: $entity" }
    val queries = this.entitiesQueries
    queries.insertEntityRecord(source, kind.name)
    val record = this.ledgerQueries.lastId().awaitAsOne()
    queries.insertTypedRecord(record, entity)
    queries.insertEntityFact(record)
    val fact = this.ledgerQueries.lastId().awaitAsOne()
    val name = queries.entityName(entity).awaitAsOne()
    queries.insertReportedName(fact, nameKey(name), name)
    return record
}

private suspend fun MoneyManagerDatabase.withdrawRefusal(
    entity: Long,
    kind: EntityKind,
    fact: TypedFact,
    change: Long,
) {
    val refusals =
        when (fact) {
            is TypedFact.Name -> {
                this.decisionsQueries.refusedNames(entity, nameKey(fact.name)).awaitAsList()
            }

            is TypedFact.Owner -> {
                this.decisionsQueries.refusedOwners(entity, fact.person).awaitAsList()
            }

            is TypedFact.Through -> {
                this.decisionsQueries.refusedThroughs(entity, fact.pattern).awaitAsList()
            }

            is TypedFact.NewOwner, is SavedIdentifier, is TypedFact.Kind, is TypedFact.Decimals -> {
                emptyList()
            }

            else -> {
                val identifier = fact.reportedIdentifier()
                this.decisionsQueries.refusedIdentifiers(entity, identifierTypeId(kind, identifier), identifier.value).awaitAsList()
            }
        }
    for (decision in refusals) {
        this.decisionsQueries.withdrawDecision(decision, change)
        entityDecisionHistory(decision, change, "REMOVED")
    }
}

private fun TypedFact.reportedIdentifier(): ReportedIdentifier =
    when (this) {
        is TypedFact.AccountId -> identifier.reportedIdentifier()
        is TypedFact.AssetId -> identifier.reportedIdentifier()
        is TypedFact.PersonId -> identifier.reportedIdentifier()
        else -> error("$this is not an identifier")
    }

private suspend fun MoneyManagerDatabase.identifierTypeId(
    kind: EntityKind,
    identifier: ReportedIdentifier,
): Long {
    val queries = this.entitiesQueries
    queries.identifierType(kind.name, identifier.type).awaitAsOneOrNull()?.let { return it.id }
    queries.insertIdentifierType(kind.name, identifier.type, if (identifier.shareable) 1 else 0)
    val created = queries.identifierType(kind.name, identifier.type).awaitAsOne().id
    if (identifier.providerCode) this.assetsQueries.markProviderCodeType(created)
    return created
}

private const val THROUGH_LABEL = "Goes through"

/** An identifier the entity already has, by its stored type, which an edit saves as typed. */
internal data class SavedIdentifier(
    val type: Long,
    val value: String,
) : TypedFact
