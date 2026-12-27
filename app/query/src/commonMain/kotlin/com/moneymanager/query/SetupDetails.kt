package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.di.repositories
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountSnapshot
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.domain.model.accounts.assetKey
import com.moneymanager.domain.model.accounts.survivor

/** An entity as it is after merges, with those merged into it, and what is said of its names and codes. */
private class Members(
    val target: Long,
    val all: List<Long>,
    private val facts: FactsSaid,
) {
    fun said(of: List<Long>): Said = facts.said(of)
}

private suspend fun members(
    database: LedgerDatabase,
    entity: Long,
): Members {
    val merges =
        database.read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }

    fun survivor(id: Long) = generateSequence(id) { merges[it] }.take(merges.size + 1).last()
    val target = survivor(entity)
    val all = listOf(target) + merges.keys.filter { survivor(it) == target }
    return Members(target, all, factsSaid(database, all))
}

/** Who says that each of the accounts is [person]'s own, by the account it is after merges. */
private suspend fun owned(
    database: LedgerDatabase,
    person: Members,
): Map<Long, Said> {
    val rows =
        database.read.accountPagesQueries
            .ownerFactsOfPerson(person.all)
            .awaitAsList()
    val merges =
        database.read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    val accounts = rows.map { it.account_id }.distinct()
    val facts = factsSaid(database, accounts)
    return rows
        .groupBy { row -> generateSequence(row.account_id) { merges[it] }.take(merges.size + 1).last() }
        .mapValues { [_, of] -> facts.said(of.map { it.fact_id }) }
}

/** The name it is shown by with who says it, and the other names. */
private suspend fun names(
    database: LedgerDatabase,
    members: Members,
    shown: String,
): Pair<Said, List<AboutName>> {
    val names =
        database.read.accountPagesQueries
            .namesOfAccount(members.all)
            .awaitAsList()
            .groupBy { it.name_key }
            .values
            .map { rows -> AboutName(rows.first().name, members.said(rows.map { it.fact_id })) }
    return (names.firstOrNull { it.name == shown }?.said ?: Said(emptyList(), true)) to names.filter { it.name != shown }
}

private suspend fun codes(
    database: LedgerDatabase,
    members: Members,
): List<AboutIdentifier> =
    database.read.accountPagesQueries
        .identifierFactsOfAccount(members.all)
        .awaitAsList()
        .groupBy { it.type_name to it.identifier_value }
        .map { [key, rows] -> AboutIdentifier(key.first, key.second, members.said(rows.map { it.fact_id })) }

private suspend fun merged(
    database: LedgerDatabase,
    members: Members,
): List<AboutMerge> =
    database.read.accountPagesQueries
        .mergesIntoAccount(members.all)
        .awaitAsList()
        .map(AboutMergeMapper::map)

private suspend fun details(
    database: LedgerDatabase,
    entity: Long,
): List<Identifier> =
    database.read.attributesQueries
        .entityAttributes(entity)
        .awaitAsList()
        .map(EntityAttributeMapper::map)

private suspend fun deletable(
    database: LedgerDatabase,
    entity: Long,
): Boolean =
    database.read.entitiesQueries
        .sourceRecordsAbout(entity)
        .awaitAsOne() == 0L &&
        database.read.entitiesQueries
            .entityUses(entity)
            .awaitAsOne() == 0L

internal suspend fun personDetail(
    database: LedgerDatabase,
    id: Long,
): PersonDetail? {
    val members = members(database, id)
    val person =
        database.read.queriesQueries
            .everyPerson()
            .awaitAsList()
            .firstOrNull { it.id == members.target } ?: return null
    val snapshot = database.repositories.accounts.snapshot()
    val accounts =
        snapshot.accounts.filter { entry -> entry.account.key is AccountKey.Linked && entry.owners.any { it.id == members.target } }
    val [shownName, names] = names(database, members, person.name)
    return PersonDetail(
        members.target,
        person.name,
        person.favourite,
        database.read.accountPagesQueries
            .nameChosenForAccount(members.target)
            .awaitAsOne(),
        shownName,
        names,
        details(database, members.target),
        accounts,
        owned(database, members),
        paymentsBetween(database, snapshot, accounts),
        merged(database, members),
        deletable(database, members.target),
    )
}

/** Those between an account of [theirs] that isn't ours and an account that is: one for each asset of a transaction. */
private suspend fun paymentsBetween(
    database: LedgerDatabase,
    snapshot: AccountSnapshot,
    theirs: List<AccountEntry>,
): List<PersonPayment> {
    val others = theirs.filter { !it.own }.mapNotNull { (it.account.key as? AccountKey.Linked)?.id }.toSet()
    if (others.isEmpty()) return emptyList()
    val entries =
        snapshot.accounts
            .mapNotNull { entry -> (entry.account.key as? AccountKey.Linked)?.let { it.id to entry } }
            .toMap()
    val assets = SetupQueries(database).assets().associateBy { it.id }
    val rows =
        others
            .chunked(IN_LIMIT)
            .flatMap {
                database.read.queriesQueries
                    .paymentsTouching(it)
                    .awaitAsList()
            }.distinct()
    return rows
        .groupBy { it.transaction_id }
        .values
        .flatMap { legs ->
            val ours = legs.filter { entries[it.account_id]?.own == true }
            if (ours.isEmpty()) return@flatMap emptyList()
            legs
                .filter { it.account_id in others }
                .groupBy { assetKey(it.asset_id, it.asset) }
                .mapNotNull { [key, moved] ->
                    val amount = moved.fold(BigDecimal.ZERO) { total, leg -> total + BigDecimal(leg.amount) }
                    if (amount.compareTo(BigDecimal.ZERO) == 0) return@mapNotNull null
                    val known = moved.first().asset_id?.let(assets::get)
                    val asset =
                        AssetName(key, known?.symbol ?: moved.first().asset, known?.kind, known?.decimals?.toInt())
                    val them = entries[moved.first().account_id]?.account?.name.orEmpty()
                    val us = ours.firstNotNullOfOrNull { entries[it.account_id]?.account?.name }.orEmpty()
                    val paid = amount > BigDecimal.ZERO
                    val leg = legs.first()
                    PersonPayment(
                        leg.transaction_id,
                        leg.event_date,
                        leg.description,
                        if (paid) us else them,
                        if (paid) them else us,
                        asset,
                        amount,
                    )
                }
        }.sortedWith(compareByDescending<PersonPayment> { it.date }.thenByDescending { it.transaction })
}

internal suspend fun assetDetail(
    database: LedgerDatabase,
    id: Long,
): AssetDetail? {
    val members = members(database, id)
    val asset = SetupQueries(database).assets().firstOrNull { it.id == members.target } ?: return null
    val key = AssetKey.Linked(members.target)
    val holdings =
        database.repositories.accounts
            .snapshot()
            .accounts
            .filter { it.own }
            .mapNotNull { entry ->
                entry.balances
                    .filter { it.asset.key == key }
                    .takeIf { it.isNotEmpty() }
                    ?.let { entry.copy(balances = it) }
            }
    val [shownName, names] = names(database, members, asset.name)
    return AssetDetail(
        members.target,
        asset.symbol,
        asset.name,
        asset.kind,
        asset.decimals,
        shownName,
        names,
        codes(database, members),
        holdings,
        details(database, members.target),
        merged(database, members),
        deletable(database, members.target),
    )
}
