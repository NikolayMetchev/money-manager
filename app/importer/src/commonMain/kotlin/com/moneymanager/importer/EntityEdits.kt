package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.survivorOf
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.SavedIdentifier
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.observationmatcher.LEDGER_DECIMALS
import com.moneymanager.observationmatcher.nameKey
import com.moneymanager.regex.compileRegex

/**
 * Creates an entity that no source names yet, with what is known about it, as one change. What the person typed says
 * outright which entity it is.
 */
suspend fun LedgerDatabase.createEntity(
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

private suspend fun LedgerDatabase.insertTypedEntity(
    kind: EntityKind,
    name: String,
    change: Long,
): Long {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "An entity name is required" }
    this.write.entitiesQueries.insertEntity(kind.name, trimmed)
    val id =
        this.read.ledgerQueries
            .lastId()
            .awaitAsOne()
    when (kind) {
        EntityKind.ACCOUNT -> {
            this.write.entitiesQueries.insertAccount(id)
        }

        EntityKind.PERSON -> {
            this.write.entitiesQueries.insertPerson(id)
        }

        EntityKind.ASSET -> {
            this.write.assetsQueries.insertAsset(id, trimmed)
            this.write.entitiesQueries.addEntityHistory(change, id, "ADDED", "SHOWN_SYMBOL", "Symbol", trimmed)
        }
    }
    this.write.entitiesQueries.addNameHistory(change, id, "ADDED", trimmed)
    return id
}

/** Creates the people that the facts name as new owners, and says them as owners. */
private suspend fun LedgerDatabase.withNewOwners(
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
internal suspend fun LedgerDatabase.confirmEntity(
    entity: Long,
    change: Long,
    at: ChangeStamp,
) = typeFacts(entity, kindOf(entity), confirmed(entity), change, at)

/**
 * Adds what a person typed about an entity. Editing an entity confirms it: the names and identifiers it has are saved as
 * typed beside what the files say, so it stays if its files are removed. Saying something again that was refused before
 * withdraws the refusal.
 */
suspend fun LedgerDatabase.addEntityFacts(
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
suspend fun LedgerDatabase.removeEntityFact(
    entity: Long,
    fact: TypedFact,
    at: ChangeStamp,
) {
    entityEdit(at) { change ->
        val kind = kindOf(entity)
        typeFacts(entity, kind, confirmed(entity), change, at)
        val reads = read.entitiesQueries
        val writes = write.entitiesQueries
        when (fact) {
            is TypedFact.Name -> {
                val key = nameKey(fact.name)
                val typed = reads.typedNameFacts(entity, key).awaitAsList()
                typed.forEach { writes.deleteEntityFact(it) }
                if (reads.nameSaidBySources(entity, key).awaitAsOne() > 0) {
                    refuse(change) { this.write.decisionsQueries.refuseEntityName(it, entity, key) }
                } else if (typed.isNotEmpty()) {
                    writes.addEntityHistory(change, entity, "REMOVED", "NAME", "Name", fact.name.trim())
                }
            }

            is TypedFact.Owner -> {
                val typed = reads.typedOwnerFacts(entity, fact.person).awaitAsList()
                typed.forEach { writes.deleteEntityFact(it) }
                if (reads.ownerSaidBySources(entity, fact.person).awaitAsOne() > 0) {
                    refuse(change) { this.write.decisionsQueries.refuseAccountOwner(it, entity, fact.person) }
                } else if (typed.isNotEmpty()) {
                    writes.addEntityHistory(change, entity, "REMOVED", "OWNER", "Owner", fact.person.toString())
                }
            }

            is TypedFact.Through -> {
                val typed = reads.typedThroughFacts(entity, fact.pattern).awaitAsList()
                typed.forEach { writes.deleteEntityFact(it) }
                if (reads.throughSaidBySources(entity, fact.pattern).awaitAsOne() > 0) {
                    refuse(change) { this.write.decisionsQueries.refuseAccountThrough(it, entity, fact.pattern) }
                } else if (typed.isNotEmpty()) {
                    writes.addEntityHistory(change, entity, "REMOVED", "THROUGH", THROUGH_LABEL, fact.pattern)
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
                val typed = reads.typedIdentifierFacts(entity, type, identifier.value).awaitAsList()
                typed.forEach { writes.deleteEntityFact(it) }
                if (reads.identifierSaidBySources(entity, type, identifier.value).awaitAsOne() > 0) {
                    refuse(change) { this.write.decisionsQueries.refuseEntityIdentifier(it, entity, type, identifier.value) }
                } else if (typed.isNotEmpty()) {
                    writes.addEntityHistory(change, entity, "REMOVED", "IDENTIFIER", identifier.type, identifier.value)
                }
            }
        }
    }
}

/** Renaming keeps the old names, so the next file that uses one still finds it. The new one is chosen to be shown. */
suspend fun LedgerDatabase.renameEntity(
    entity: Long,
    name: String,
    at: ChangeStamp,
): Boolean {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "An entity name is required" }
    if (this.read.entitiesQueries
            .entityName(entity)
            .awaitAsOne() == trimmed
    ) {
        return false
    }
    entityEdit(at) { change ->
        val kind = kindOf(entity)
        val key = nameKey(trimmed)
        withdrawRefusal(entity, kind, TypedFact.Name(trimmed), change)
        // A new spelling of a name takes the place of what was typed before, which would count as typed already.
        forgetTypedName(entity, key)
        val kept = confirmed(entity).filterNot { it is TypedFact.Name && nameKey(it.name) == key }
        typeFacts(entity, kind, kept + TypedFact.Name(trimmed), change, at)
        entityDecision(change) { this.write.decisionsQueries.chooseEntityName(it, entity, key) }
    }
    return true
}

private suspend fun LedgerDatabase.forgetTypedName(
    entity: Long,
    key: String,
) {
    for (fact in read.entitiesQueries.typedNameFacts(entity, key).awaitAsList()) write.entitiesQueries.deleteEntityFact(fact)
}

/**
 * Shows the asset after an amount by one of its identifiers, or one of an asset merged into it. The symbol a person chose holds
 * as long as the asset has it.
 */
suspend fun LedgerDatabase.chooseSymbol(
    asset: Long,
    type: String,
    value: String,
    at: ChangeStamp,
) {
    val merges =
        read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    val target = survivorOf(asset, merges)
    require(kindOf(target) == EntityKind.ASSET) { "Only an asset has a symbol" }
    val stored = read.entitiesQueries.identifierType(EntityKind.ASSET.name, type).awaitAsOneOrNull()
    val typeId = requireNotNull(stored) { "No identifier $type" }.id
    val has =
        (listOf(target) + merges.keys.filter { survivorOf(it, merges) == target }).any { one ->
            read.entitiesQueries
                .identifiersOf(one)
                .awaitAsList()
                .any { it.type_id == typeId && it.identifier_value == value }
        }
    require(has) { "It has no $type $value" }
    if (read.assetsQueries.chosenSymbol(target).awaitAsOneOrNull() == value) return
    entityEdit(at) { change ->
        typeFacts(target, EntityKind.ASSET, confirmed(target) + SavedIdentifier(typeId, value), change, at)
        entityDecision(change) { this.write.decisionsQueries.chooseAssetSymbol(it, target, typeId, value) }
    }
}

/** Any name the pattern matches, whole, means this entity. If two patterns fit one name, a person is asked. */
suspend fun LedgerDatabase.setEntityPattern(
    entity: Long,
    pattern: String,
    at: ChangeStamp,
): Long {
    require(pattern.isNotBlank()) { "A pattern is required" }
    compileRegex(pattern)
    return entityEdit(at) { change -> entityDecision(change) { this.write.decisionsQueries.setEntityPattern(it, entity, pattern) } }
}

/** In the files of this institution, this name means this entity. */
suspend fun LedgerDatabase.setInstitutionName(
    entity: Long,
    institution: String,
    name: String,
    at: ChangeStamp,
): Long {
    require(institution.isNotBlank() && name.isNotBlank()) { "An institution and a name are required" }
    return entityEdit(at) { change ->
        entityDecision(change) { this.write.decisionsQueries.setInstitutionName(it, entity, institution.trim(), nameKey(name)) }
    }
}

/**
 * Deletes an entity that only a person describes and nothing needs. What they typed and decided about it goes too, and
 * stays in its history. Otherwise it can be merged.
 */
suspend fun LedgerDatabase.deleteEntity(
    entity: Long,
    at: ChangeStamp,
) {
    settleWaiting()
    entityEdit(at) { change ->
        val reads = read.entitiesQueries
        val writes = write.entitiesQueries
        val name = reads.entityName(entity).awaitAsOne()
        require(reads.sourceRecordsAbout(entity).awaitAsOne() == 0L) { "A source describes $name, so it can only be merged" }
        require(reads.entityUses(entity).awaitAsOne() == 0L) { "$name is still used, so it can only be merged" }
        for (decision in this.read.decisionsQueries
            .decisionsAboutEntity(entity)
            .awaitAsList()) {
            if (this.read.decisionsQueries
                    .decisionInForce(decision)
                    .awaitAsOne()
            ) {
                this.write.decisionsQueries.withdrawDecision(decision, change)
                entityDecisionHistory(decision, change, "REMOVED")
            }
            this.write.decisionsQueries.deleteDecision(decision)
        }
        removeFeeAccountLinks(entity, change)
        for (record in reads.typedRecordsOf(entity).awaitAsList()) writes.removeEntityRecord(record)
        // Its names and identifiers go before it does.
        keepFactHistory(change)
        writes.addNameHistory(change, entity, "REMOVED", name)
        writes.deleteEntity(entity)
    }
}

/** Every change to an entity is one change, after which records and transactions are worked out again. */
internal suspend fun <T> LedgerDatabase.entityEdit(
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
internal suspend fun LedgerDatabase.entityDecision(
    change: Long,
    write: suspend (Long) -> Unit,
): Long {
    this.write.decisionsQueries.insertDecision(change)
    val decision =
        this.read.ledgerQueries
            .lastId()
            .awaitAsOne()
    write(decision)
    entityDecisionHistory(decision, change, "ADDED")
    return decision
}

internal suspend fun LedgerDatabase.entityDecisionHistory(
    decision: Long,
    change: Long,
    action: String,
) {
    for (fact in this.read.decisionsQueries
        .entityDecisionFacts(decision)
        .awaitAsList()) {
        this.write.entitiesQueries.addEntityHistory(change, fact.entity_id, action, fact.fact, fact.label, fact.value_)
    }
}

private suspend fun LedgerDatabase.refuse(
    change: Long,
    write: suspend (Long) -> Unit,
) {
    entityDecision(change, write)
}

internal suspend fun LedgerDatabase.kindOf(entity: Long): EntityKind =
    EntityKind.valueOf(
        this.read.entitiesQueries
            .entityKind(entity)
            .awaitAsOne(),
    )

/**
 * The names and identifiers that the entity has now, which an edit saves as typed. Of a fee account, the name the app gave it.
 * A name spelt several ways is saved as it is shown, so that confirming it doesn't rename the entity.
 */
private suspend fun LedgerDatabase.confirmed(entity: Long): List<TypedFact> {
    val queries = read.entitiesQueries
    val shown = queries.entityName(entity).awaitAsOne()
    val names =
        queries
            .namesOf(entity)
            .awaitAsList()
            .sortedByDescending { it.name == shown }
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
private suspend fun LedgerDatabase.typeFacts(
    entity: Long,
    kind: EntityKind,
    facts: List<TypedFact>,
    change: Long,
    at: ChangeStamp,
) {
    val queries = write.entitiesQueries
    val fresh = facts.filterNot { alreadyTyped(entity, kind, it) }.distinct()
    if (fresh.isEmpty()) return
    require(fresh.count { it is TypedFact.Kind } <= 1 && fresh.count { it is TypedFact.Decimals } <= 1) {
        "An asset has one kind and one number of decimals"
    }
    val source = this.newTypedSource(change, at)
    queries.insertEntityRecord(source, kind.name)
    val record =
        this.read.ledgerQueries
            .lastId()
            .awaitAsOne()
    queries.insertTypedRecord(record, entity)
    for (fact in fresh) {
        queries.insertEntityFact(record)
        val id =
            this.read.ledgerQueries
                .lastId()
                .awaitAsOne()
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
                queries.linkEntityHistorySource(read.ledgerQueries.lastId().awaitAsOne(), source)
            }

            is TypedFact.NewOwner -> {
                error("A new owner is made a person first")
            }

            is TypedFact.Kind -> {
                require(kind == EntityKind.ASSET) { "Only an asset has a kind" }
                write.assetsQueries.insertAssetKind(id, fact.kind.name)
            }

            is TypedFact.Decimals -> {
                require(kind == EntityKind.ASSET && fact.decimals in 0..LEDGER_DECIMALS) { "An asset has 0 to 18 decimals" }
                write.assetsQueries.insertAssetDecimals(id, fact.decimals.toLong())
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

private suspend fun LedgerDatabase.alreadyTyped(
    entity: Long,
    kind: EntityKind,
    fact: TypedFact,
): Boolean {
    val queries = read.entitiesQueries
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
            read.assetsQueries.typedKind(entity).awaitAsOneOrNull() == fact.kind.name
        }

        is TypedFact.Decimals -> {
            read.assetsQueries.typedDecimals(entity).awaitAsOneOrNull() == fact.decimals.toLong()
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
private suspend fun LedgerDatabase.typedPersonRecord(
    source: Long,
    person: Long,
): Long {
    require(kindOf(person) == EntityKind.PERSON) { "An owner must be a person" }
    return typedRecord(source, person, EntityKind.PERSON)
}

/** An entity record of the source that a person typed as being the entity, by its name. */
internal suspend fun LedgerDatabase.typedRecord(
    source: Long,
    entity: Long,
    kind: EntityKind,
): Long {
    require(kindOf(entity) == kind) { "Not a ${kind.name.lowercase()}: $entity" }
    val reads = read.entitiesQueries
    val writes = write.entitiesQueries
    writes.insertEntityRecord(source, kind.name)
    val record =
        this.read.ledgerQueries
            .lastId()
            .awaitAsOne()
    writes.insertTypedRecord(record, entity)
    writes.insertEntityFact(record)
    val fact =
        this.read.ledgerQueries
            .lastId()
            .awaitAsOne()
    val name = reads.entityName(entity).awaitAsOne()
    writes.insertReportedName(fact, nameKey(name), name)
    return record
}

private suspend fun LedgerDatabase.withdrawRefusal(
    entity: Long,
    kind: EntityKind,
    fact: TypedFact,
    change: Long,
) {
    val refusals =
        when (fact) {
            is TypedFact.Name -> {
                this.read.decisionsQueries
                    .refusedNames(entity, nameKey(fact.name))
                    .awaitAsList()
            }

            is TypedFact.Owner -> {
                this.read.decisionsQueries
                    .refusedOwners(entity, fact.person)
                    .awaitAsList()
            }

            is TypedFact.Through -> {
                this.read.decisionsQueries
                    .refusedThroughs(entity, fact.pattern)
                    .awaitAsList()
            }

            is TypedFact.NewOwner, is SavedIdentifier, is TypedFact.Kind, is TypedFact.Decimals -> {
                emptyList()
            }

            else -> {
                val identifier = fact.reportedIdentifier()
                this.read.decisionsQueries
                    .refusedIdentifiers(entity, identifierTypeId(kind, identifier), identifier.value)
                    .awaitAsList()
            }
        }
    for (decision in refusals) {
        this.write.decisionsQueries.withdrawDecision(decision, change)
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

private suspend fun LedgerDatabase.identifierTypeId(
    kind: EntityKind,
    identifier: ReportedIdentifier,
): Long {
    val reads = read.entitiesQueries
    val writes = write.entitiesQueries
    reads.identifierType(kind.name, identifier.type).awaitAsOneOrNull()?.let { return it.id }
    writes.insertIdentifierType(kind.name, identifier.type, if (identifier.shareable) 1 else 0)
    val created = reads.identifierType(kind.name, identifier.type).awaitAsOne().id
    if (identifier.providerCode) this.write.assetsQueries.markProviderCodeType(created)
    return created
}

private const val THROUGH_LABEL = "Goes through"
