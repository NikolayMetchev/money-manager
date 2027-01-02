package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.observationmatcher.nameKey
import com.moneymanager.regex.PortableRegex
import com.moneymanager.regex.compileRegex
import com.moneymanager.regex.firstMatch
import kotlin.time.Instant

/** Says again which account, person and asset each record is about. */
internal suspend fun LedgerDatabase.refreshRecognition(
    change: Long,
    catalogues: ReadCatalogues = ReadCatalogues(),
) {
    refreshAccountRecognition(change, catalogues)
    refreshAssetRecognition(change, catalogues)
}

internal suspend fun LedgerDatabase.refreshAccountRecognition(
    change: Long,
    catalogues: ReadCatalogues = ReadCatalogues(),
) {
    materialiseCatalogueRecords("ACCOUNT", catalogues)
    materialiseCatalogueRecords("PERSON", catalogues)
    val people = resolveEntityKind("PERSON", change)
    val accounts = resolveEntityKind("ACCOUNT", change, people.entities)
    if (read.entitiesQueries
            .catalogueOwnersInUse()
            .awaitAsList()
            .isNotEmpty()
    ) {
        resolveEntityKind("PERSON", change)
    }
    val merges =
        read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }

    val throughByReport = accounts.reports.associate { it.id to it.through }
    // Only the lines that are read as something else than before are written.
    val linked =
        read.ledgerQueries
            .matchingLineAccounts()
            .awaitAsList()
            .associate { it.record_line_id to it.account_id }
    val passed =
        read.entitiesQueries
            .allLineThrough()
            .awaitAsList()
            .groupBy({ it.record_line_id }, { it.account_id })
    for (line in read.entitiesQueries.lineAccountReports().awaitAsList()) {
        val account = accounts.entities[line.account_record_id]?.let { followEntityMerge(it, merges) }
        val through =
            if (account == null) {
                emptyList()
            } else {
                throughByReport[line.account_record_id]
                    .orEmpty()
                    .mapNotNull { accounts.entities[it] }
                    .map { followEntityMerge(it, merges) }
                    .distinct()
            }
        if (account != linked[line.record_line_id]) {
            if (account == null) {
                write.entitiesQueries.clearLineAccount(line.record_line_id)
            } else {
                write.entitiesQueries.saveLineAccount(line.record_line_id, account)
            }
        }
        if (through != passed[line.record_line_id].orEmpty()) {
            write.entitiesQueries.clearLineThrough(line.record_line_id)
            through.forEachIndexed { index, via -> write.entitiesQueries.saveThrough(line.record_line_id, index.toLong(), via) }
        }
    }
    nameFeeAccounts(change)
}

private data class ResolvedIdentities(
    val reports: List<IdentityReport>,
    val entities: Map<Long, Long>,
)

private data class ThroughPattern(
    val recordId: Long,
    val pattern: PortableRegex,
    val names: List<String>,
    val identifiers: List<String>,
) {
    /** What it leaves of a name that is written its way, or null. */
    fun rest(name: String): String? =
        pattern
            .firstMatch(name)
            ?.takeIf { it.value == name }
            ?.groupValues
            ?.getOrNull(1)
}

private data class ThroughRoute(
    val names: List<String>,
    val accounts: List<Long> = emptyList(),
    val ambiguous: Boolean = false,
)

private fun followThrough(
    names: List<String>,
    patterns: List<ThroughPattern>,
): ThroughRoute {
    var effective = names
    val accounts = mutableListOf<Long>()
    val visited = mutableSetOf<String>()
    while (effective.size == 1 && visited.add(effective.single())) {
        val name = effective.single()
        val hits: List<Pair<ThroughPattern, String>> =
            patterns
                .mapNotNull { pattern -> pattern.rest(name)?.let { pattern to it } }
                .distinctBy { Triple(it.first.names, it.first.identifiers, it.second) }
        if (hits.isEmpty()) return ThroughRoute(effective, accounts)
        // In CRV*PAYPAL *UBER, PayPal is still to be read in what Curve leaves, with the same end: Curve comes first.
        val hit =
            hits.singleOrNull { [pattern, rest] -> hits.all { it.first === pattern || it.first.rest(rest) == it.second } }
                ?: return ThroughRoute(effective, accounts, ambiguous = true)
        if (hit.first.recordId in accounts || hit.second.isBlank()) break
        accounts.add(hit.first.recordId)
        effective = listOf(hit.second)
    }
    return ThroughRoute(effective, accounts)
}

private suspend fun LedgerDatabase.loadIdentityReports(
    kind: String,
    people: Map<Long, Long>,
): List<IdentityReport> {
    val queries = read.entitiesQueries
    val names = queries.identityReportNames(kind).awaitAsList().groupBy { it.entity_record_id }
    val identifiers = queries.identityReportIdentifiers(kind).awaitAsList().groupBy { it.entity_record_id }
    val reports = queries.identityReports(kind).awaitAsList()
    val catalogueOwners = if (kind == "PERSON") queries.catalogueOwnersInUse().awaitAsList().toSet() else emptySet()
    val kinds =
        if (kind ==
            "ASSET"
        ) {
            read.assetsQueries
                .assetReportKinds()
                .awaitAsList()
                .associate { it.entity_record_id to it.asset_kind }
        } else {
            emptyMap()
        }
    val decimals =
        if (kind ==
            "ASSET"
        ) {
            read.assetsQueries
                .assetReportDecimals()
                .awaitAsList()
                .associate { it.entity_record_id to it.decimals }
        } else {
            emptyMap()
        }
    val institutions =
        queries.institutionNames(kind).awaitAsList().associate { [institution, name, entity] -> (nameKey(institution) to name) to entity }
    val patterns = queries.namePatterns(kind).awaitAsList().map { it.entity_id to compileRegex(it.pattern) }
    val through =
        if (kind == "ACCOUNT") {
            queries.identityReportThrough().awaitAsList().map {
                ThroughPattern(
                    it.entity_record_id,
                    compileRegex(it.pattern),
                    names[it.entity_record_id].orEmpty().map { name -> name.name_key }.sorted(),
                    identifiers[it.entity_record_id].orEmpty().map { id -> id.identifier_value }.sorted(),
                )
            }
        } else {
            emptyList()
        }
    val passingOn = through.map { it.recordId }.toSet()
    val ownerReports = if (kind == "ACCOUNT") queries.identityReportOwners().awaitAsList().groupBy { it.entity_record_id } else emptyMap()
    val personNames =
        if (kind ==
            "ACCOUNT"
        ) {
            queries.identityReportNames("PERSON").awaitAsList().groupBy { it.entity_record_id }
        } else {
            emptyMap()
        }
    val ownOwners =
        reports.filter { it.from_own_line }.groupBy { it.source_id }.mapValues { [_, owned] ->
            owned.flatMap { ownerReports[it.id].orEmpty() }.mapNotNull { people[it.person_record_id] }.toSet()
        }
    return reports.map { report ->
        val reportedNames =
            // A claim that names only a person is about their account. What a person typed about an account names nothing.
            names[report.id].orEmpty().map { it.name }.ifEmpty {
                if (report.typed_entity_id != null) return@ifEmpty emptyList()
                ownerReports[report.id].orEmpty().flatMap { owner -> personNames[owner.person_record_id].orEmpty().map { it.name } }
            }
        val reportedIdentifiers =
            identifiers[report.id]
                .orEmpty()
                .map { ReportedIdentifier(it.identifier_type, it.identifier_value, it.shareable == 1L, it.provider_code) }
                .toSet()
        val institutionIds =
            report.institution
                ?.let { institution ->
                    reportedNames.mapNotNull { institutions[nameKey(institution) to nameKey(it)] }.distinct()
                }.orEmpty()
        val patternIds =
            patterns
                .filter { [_, pattern] -> reportedNames.any { text -> pattern.firstMatch(text)?.value == text } }
                .map { it.first }
                .distinct()
        val explicit = report.typed_entity_id ?: institutionIds.singleOrNull() ?: patternIds.singleOrNull()
        val sameHolder =
            !report.from_own_line && reportedIdentifiers.none { !it.shareable } &&
                ownerReports[report.id].orEmpty().any { people[it.person_record_id] in ownOwners[report.source_id].orEmpty() }
        val ambiguous = explicit == null && (institutionIds.size > 1 || patternIds.size > 1 || sameHolder)
        val route =
            if (explicit == null &&
                !report.from_own_line
            ) {
                followThrough(reportedNames, through)
            } else {
                ThroughRoute(reportedNames)
            }
        IdentityReport(
            report.id,
            report.source_id,
            Instant.parse(report.produced_at),
            report.from_own_line,
            route.names,
            reportedIdentifiers,
            report.previous_entity_id,
            explicit,
            route.accounts,
            report.typed_entity_id != null,
            ambiguous || route.ambiguous,
            reportedNames,
            report.catalog && report.id !in catalogueOwners,
            kinds[report.id],
            decimals[report.id],
            ownerReports[report.id].orEmpty().mapNotNull { people[it.person_record_id] }.toSet(),
            report.id in passingOn,
        )
    }
}

private suspend fun LedgerDatabase.resolveEntityKind(
    kind: String,
    change: Long,
    people: Map<Long, Long> = emptyMap(),
): ResolvedIdentities {
    val reads = read.entitiesQueries
    val writes = write.entitiesQueries
    val reports = this.loadIdentityReports(kind, people)
    val ambiguous = if (kind == "ASSET") ambiguousProviderReports(reports) else emptySet()
    val raw = reports.map { if (it.id in ambiguous) it.copy(ambiguous = true) else it }
    val groups =
        groupIdentities(raw, kind).let { first -> if (kind == "ACCOUNT") regroupHoldersOwnAccounts(raw, first) ?: first else first }
    val existing = reads.entitiesOfKind(kind).awaitAsList().associate { it.id to it.name }
    val preferredNames = reads.chosenEntityNames(kind).awaitAsList().associate { it.entity_id to it.name_key }
    val mapped = mutableMapOf<Long, Long>()
    val assigned = mutableSetOf<Long>()
    // A statement's account keeps the entity it had, ahead of a payee that it no longer shares it with.
    for (group in groups.sortedByDescending { it.isSpokenFor }) {
        val entity = this.saveRecognisedEntity(kind, group, existing, preferredNames, assigned, change)
        assigned.add(entity)
        for (report in group.reports) {
            mapped[report.id] = entity
            if (report.previous != entity) {
                writes.putRecordEntity(report.id, entity)
                report.previous?.let { this.recordAssetHistory(report, it, "REMOVED", change) }
                this.recordAssetHistory(report, entity, "ADDED", change)
            }
        }
    }
    for (report in raw.filter { it.id !in mapped }) {
        writes.clearRecordEntity(report.id)
        report.previous?.let { this.recordAssetHistory(report, it, "REMOVED", change) }
    }
    return ResolvedIdentities(raw, mapped)
}

private suspend fun LedgerDatabase.saveRecognisedEntity(
    kind: String,
    group: IdentityGroup,
    existing: Map<Long, String>,
    preferredNames: Map<Long, String>,
    assigned: Set<Long>,
    change: Long,
): Long {
    val queries = write.entitiesQueries
    val previous =
        group.forced ?: group.reports
            .mapNotNull { it.previous }
            .distinct()
            .sorted()
            .firstOrNull { it !in assigned && it in existing }
    val chosen = previous?.let { preferredNames[it] }?.let(group::chosenName)
    val name =
        chosen ?: if (group.forced != null && group.reports.none { it.own || it.typed }) {
            existing[group.forced] ?: group.displayName()
        } else {
            group.displayName()
        }
    return if (previous == null) {
        queries.insertEntity(kind, name)
        val id = read.ledgerQueries.lastId().awaitAsOne()
        when (kind) {
            "ACCOUNT" -> {
                queries.insertAccount(id)
            }

            "PERSON" -> {
                queries.insertPerson(id)
            }

            "ASSET" -> {
                val symbol = group.assetSymbol()
                write.assetsQueries.insertAsset(id, symbol)
                queries.addEntityHistory(change, id, "ADDED", "SHOWN_SYMBOL", "Symbol", symbol)
            }

            else -> {
                error("Unsupported entity kind $kind")
            }
        }
        queries.addNameHistory(change, id, "ADDED", name)
        id
    } else {
        val oldName = existing.getValue(previous)
        if (oldName != name) {
            queries.addNameHistory(change, previous, "REMOVED", oldName)
            queries.setEntityName(name, previous)
            queries.addNameHistory(change, previous, "ADDED", name)
        }
        if (kind == "ASSET") this.updateAssetSymbol(previous, group, change)
        previous
    }
}

/**
 * Writes to the history of entities what became of their names, identifiers and owners, so that replaying it gives them as
 * they are (entities.md, "Knowing that nothing is missed"). It compares rather than being told, so no way of changing them
 * can forget: a file that is removed, a record read again or a name that is refused.
 */
internal suspend fun LedgerDatabase.keepFactHistory(change: Long) {
    for (fact in read.integrityChecksQueries.factHistoryDifferences().awaitAsList()) {
        addIdentityHistory(change, fact.entity_id, fact.source_id, fact.action, fact.fact, fact.label, fact.fact_value)
    }
}

/** The kind and decimals of an asset, as its records move from one entity to another. */
private suspend fun LedgerDatabase.recordAssetHistory(
    report: IdentityReport,
    entity: Long,
    action: String,
    change: Long,
) {
    report.assetKind?.let { this.addIdentityHistory(change, entity, report.source, action, "ASSET_KIND", "Kind", it) }
    report.decimals?.let { this.addIdentityHistory(change, entity, report.source, action, "DECIMALS", "Decimals", it.toString()) }
}

private suspend fun LedgerDatabase.addIdentityHistory(
    change: Long,
    entity: Long,
    source: Long,
    action: String,
    fact: String,
    label: String,
    value: String,
) {
    this.write.entitiesQueries.addEntityHistory(change, entity, action, fact, label, value)
    write.entitiesQueries.linkEntityHistorySource(read.ledgerQueries.lastId().awaitAsOne(), source)
}

internal suspend fun LedgerDatabase.cleanupUnusedAccountPeople(change: Long) {
    val reads = read.entitiesQueries
    val writes = write.entitiesQueries
    for (id in reads.unusedAccountPeople().awaitAsList()) {
        removeFeeAccountLinks(id, change)
        writes.deleteEntity(id)
    }
}

private suspend fun LedgerDatabase.updateAssetSymbol(
    asset: Long,
    group: IdentityGroup,
    change: Long,
) {
    val old =
        this.read.assetsQueries
            .assetSymbol(asset)
            .awaitAsOne()
    val symbol = read.assetsQueries.chosenSymbol(asset).awaitAsOneOrNull() ?: group.assetSymbol()
    if (old != symbol) {
        write.entitiesQueries.addEntityHistory(change, asset, "REMOVED", "SHOWN_SYMBOL", "Symbol", old)
        write.assetsQueries.setSymbol(symbol, asset)
        write.entitiesQueries.addEntityHistory(change, asset, "ADDED", "SHOWN_SYMBOL", "Symbol", symbol)
    }
}

private suspend fun LedgerDatabase.refreshAssetRecognition(
    change: Long,
    catalogues: ReadCatalogues,
) {
    materialiseCatalogueRecords("ASSET", catalogues)
    val resolved = this.resolveEntityKind("ASSET", change)
    val merges =
        read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    val linked =
        read.ledgerQueries
            .matchingLineAssets()
            .awaitAsList()
            .associate { it.record_line_id to it.asset_id }
    for (line in read.assetsQueries.lineAssetReports().awaitAsList()) {
        val asset = resolved.entities[line.asset_record_id]?.let { followEntityMerge(it, merges) }
        if (asset == linked[line.record_line_id]) continue
        if (asset == null) {
            write.assetsQueries.clearLineAsset(line.record_line_id)
        } else {
            write.assetsQueries.saveLineAsset(line.record_line_id, asset)
        }
    }
    write.ledgerQueries.clearAssetSetAside()
    write.ledgerQueries.setAsideUnresolvedAssets()
}

internal fun followEntityMerge(
    id: Long,
    merges: Map<Long, Long>,
): Long {
    var current = id
    val seen = mutableSetOf<Long>()
    while (seen.add(current)) current = merges[current] ?: return current
    error("Entity merge cycle")
}

internal suspend fun LedgerDatabase.cleanupUnusedAssets() {
    val queries = write.entitiesQueries
    for (id in read.assetsQueries.unusedAssets().awaitAsList()) queries.deleteEntity(id)
}
