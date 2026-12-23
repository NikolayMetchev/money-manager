package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.accountLocationsInForce
import com.moneymanager.core.db.feeAccountsInForce
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** The Accounts place: what do I have, and where? */
class AccountQueries(
    private val database: MoneyManagerDatabase,
) {
    suspend fun snapshot(): AccountSnapshot =
        database.transactionWithResult {
            val queries = database.queriesQueries
            val merges =
                database.entitiesQueries
                    .activeMerges()
                    .awaitAsList()
                    .associate { it.entity_id to it.into_entity_id }

            fun survivor(id: Long): Long = survivor(id, merges)

            val linked = queries.allAccountNames().awaitAsList().associate { it.id to it.name }
            val names = queries.everyName().awaitAsList().groupBy({ survivor(it.entity_id) }, { it.name })
            val identifiers =
                queries.everyIdentifier().awaitAsList().groupBy(
                    { survivor(it.entity_id) },
                    { Identifier(it.name, it.identifier_value) },
                )
            val people =
                queries
                    .everyPerson()
                    .awaitAsList()
                    .filter { it.id !in merges }
                    .map { PersonName(it.id, it.name) }
            val peopleById = people.associateBy { it.id }
            val owners =
                queries.everyOwner().awaitAsList().groupBy({ survivor(it.account_id) }, { survivor(it.person_id) })
            val ownAccounts = ownAccounts(database)
            val fees = database.feeAccountsInForce()
            val idle =
                database.entitiesQueries
                    .idleFeeAccounts()
                    .awaitAsList()
                    .toSet()
            val removedOnly =
                database.entitiesQueries
                    .removedOnlyAccounts()
                    .awaitAsList()
                    .toSet()
            val calendars =
                database.settingsQueries
                    .holidayCalendars()
                    .awaitAsList()
                    .associate { it.id to it.name }
            val locations = database.accountLocationsInForce().mapValues { calendars.getValue(it.value) }
            val balances = balances()
            val withLegs = queries.legAccounts().awaitAsList().mapTo(mutableSetOf()) { accountKey(it.account_id, it.account) }

            fun name(id: Long) = AccountName(AccountKey.Linked(id), linked.getValue(id))

            fun entry(account: AccountName): AccountEntry {
                val held = balances[account.key].orEmpty()
                val id = (account.key as? AccountKey.Linked)?.id
                val ownedBy =
                    id
                        ?.let { owners[it] }
                        .orEmpty()
                        .distinct()
                        .mapNotNull(peopleById::get)
                return AccountEntry(
                    account,
                    ownedBy,
                    otherNames =
                        id
                            ?.let { names[it] }
                            .orEmpty()
                            .filter { it != account.name }
                            .distinct(),
                    identifiers = id?.let { identifiers[it] }.orEmpty().distinct(),
                    balances = held,
                    own = id in ownAccounts,
                    onlyUncounted = held.isEmpty() && account.key in withLegs,
                    feeAccount = fees[id]?.let(::name),
                    location = locations[id],
                )
            }
            val ours = linked.keys.filter { it !in merges && it !in idle && it !in removedOnly }.map { entry(name(it)) }
            val unlinked = withLegs.filterIsInstance<AccountKey.Named>().map { entry(AccountName(it, it.name)) }
            val comparisons =
                queries.everyComparisonAccount().awaitAsList().map {
                    AccountEntry(AccountName(AccountKey.Comparison(it.id), it.name), comparison = it.comparison)
                }
            AccountSnapshot((ours + unlinked).sortedBy { it.account.name.lowercase() } + comparisons, people)
        }

    /** What each account holds, added up here because SQLite can't add decimal text exactly. */
    private suspend fun balances(): Map<AccountKey, List<Amount>> {
        val symbols =
            database.queriesQueries
                .everyAsset()
                .awaitAsList()
                .associate { it.id to it.symbol }
        val totals = mutableMapOf<Pair<AccountKey, AssetKey>, BigDecimal>()
        val assets = mutableMapOf<AssetKey, AssetName>()
        for (leg in database.queriesQueries.countedHoldings().awaitAsList()) {
            val key = assetKey(leg.asset_id, leg.asset)
            if (key !in assets) assets[key] = AssetName(key, leg.asset_id?.let(symbols::get) ?: leg.asset)
            val holding = accountKey(leg.account_id, leg.account) to key
            totals[holding] = (totals[holding] ?: BigDecimal.ZERO) + BigDecimal(leg.amount)
        }
        return totals.entries
            .groupBy({ it.key.first }, { Amount(assets.getValue(it.key.second), it.value) })
            .mapValues { [_, amounts] -> amounts.sortedBy { it.asset.symbol } }
    }
}

/** The accounts that have an owner or a statement of their own: ours, rather than someone we only pay. */
internal suspend fun ownAccounts(database: MoneyManagerDatabase): Set<Long> {
    val merges = merges(database)
    val queries = database.queriesQueries
    return (queries.everyOwner().awaitAsList().map { it.account_id } + queries.accountsWithStatements().awaitAsList())
        .mapTo(mutableSetOf()) { survivor(it, merges) }
}

/** [ownAccounts] of these accounts only, without reading every statement. */
internal suspend fun ownAccountsAmong(
    database: MoneyManagerDatabase,
    accounts: Set<Long>,
): Set<Long> {
    val merges = merges(database)
    val queries = database.queriesQueries
    // A line can still name an account that was merged into one of these.
    val named = accounts + merges.keys.filter { survivor(it, merges) in accounts }
    val stated =
        named
            .chunked(IN_LIMIT)
            .flatMap { database.transactionsQueries.accountsWithStatementsAmong(it).awaitAsList() }
    return (queries.everyOwner().awaitAsList().map { it.account_id } + stated)
        .mapTo(mutableSetOf()) { survivor(it, merges) }
        .intersect(accounts)
}

/** The accounts that any of these people own. */
internal suspend fun accountsOwnedBy(
    database: MoneyManagerDatabase,
    people: Set<Long>,
): Set<Long> {
    val merges = merges(database)
    val owners = people + merges.keys.filter { survivor(it, merges) in people }
    return database.queriesQueries
        .everyOwner()
        .awaitAsList()
        .filter { it.person_id in owners }
        .mapTo(mutableSetOf()) { survivor(it.account_id, merges) }
}

private suspend fun merges(database: MoneyManagerDatabase): Map<Long, Long> =
    database.entitiesQueries
        .activeMerges()
        .awaitAsList()
        .associate { it.entity_id to it.into_entity_id }

private fun survivor(
    id: Long,
    merges: Map<Long, Long>,
): Long = generateSequence(id) { merges[it] }.take(merges.size + 1).last()
