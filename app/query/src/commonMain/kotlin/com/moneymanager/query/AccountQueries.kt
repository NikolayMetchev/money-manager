package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.accountLocationsInForce
import com.moneymanager.database.feeAccountsInForce
import com.moneymanager.database.sql.read.ledger.AccountActivity
import com.moneymanager.database.sql.read.ledger.ActivityOfAccount
import com.moneymanager.database.sql.read.ledger.accountPages.AccountCountedLegs
import com.moneymanager.database.sql.read.ledger.accountPages.UnlinkedCountedLegs
import tech.mappie.api.ObjectMappie

/** What one account had in a day, a month or a year, in one asset. [start] is `2026-03-14`, `2026-03` or `2026`. */
data class AccountPeriod(
    val start: String,
    val asset: AssetName,
    val cameIn: BigDecimal,
    val wentOut: BigDecimal,
    /** The transactions that moved something. */
    val payments: Int,
)

enum class PeriodLength(
    internal val characters: Int,
) {
    DAY(10),
    MONTH(7),
}

/** The Accounts place: what do I have, and where? */
class AccountQueries(
    private val database: LedgerDatabase,
) {
    suspend fun snapshot(): AccountSnapshot =
        database.transactionWithResult {
            val context = context()
            val balances = balances(context.assets)
            val queries = database.read.queriesQueries
            val withLegs = queries.legAccounts().awaitAsList().mapTo(mutableSetOf()) { accountKey(it.account_id, it.account) }
            val activity =
                database.read.accountPagesQueries
                    .accountActivity()
                    .awaitAsList()
                    .associate { it.account_id to AccountActivityMapper.map(it) }
            val unused =
                database.read.accountPagesQueries
                    .unusedAccounts()
                    .awaitAsList()
                    .toSet()

            fun entry(account: AccountName): AccountEntry {
                val id = (account.key as? AccountKey.Linked)?.id
                val done = id?.let(activity::get)
                return context.entry(
                    account,
                    balances[account.key].orEmpty(),
                    done,
                    deletable = id != null && id in unused,
                    uncounted = account.key in withLegs,
                )
            }
            val ours =
                context.linked.keys
                    .filter { it !in context.merges && it !in context.idle && it !in context.removedOnly }
                    .map { entry(context.name(it)) }
            val unlinked = withLegs.filterIsInstance<AccountKey.Named>().map { entry(AccountName(it, it.name)) }
            val comparisons =
                queries.everyComparisonAccount().awaitAsList().map {
                    AccountEntry(AccountName(AccountKey.Comparison(it.id), it.name), comparison = it.comparison)
                }
            AccountSnapshot((ours + unlinked).sortedBy { it.account.name.lowercase() } + comparisons, context.people)
        }

    /** One account, as [snapshot] gives it, without reading what the others hold. Null if there is no such account. */
    suspend fun account(id: Long): AccountEntry? =
        database.transactionWithResult {
            val context = context()
            val target = context.survivor(id)
            if (target !in context.linked) return@transactionWithResult null
            val legs =
                database.read.accountPagesQueries
                    .accountCountedLegs(target)
                    .awaitAsList()
            val totals = mutableMapOf<AssetKey, BigDecimal>()
            val names = mutableMapOf<AssetKey, AssetName>()
            for (leg in legs) {
                val key = assetKey(leg.asset_id, leg.asset)
                if (key !in names) names[key] = context.assets.name(leg.asset_id, leg.asset)
                totals[key] = (totals[key] ?: BigDecimal.ZERO) + BigDecimal(leg.amount)
            }
            val done =
                database.read.accountPagesQueries
                    .activityOfAccount(target)
                    .awaitAsOne()
                    .let(ActivityOfAccountMapper::map)
            val unused =
                target in
                    database.read.accountPagesQueries
                        .unusedAccounts()
                        .awaitAsList()
            context.entry(
                context.name(target),
                totals.map { Amount(names.getValue(it.key), it.value) }.sortedBy { it.asset.symbol },
                done,
                deletable = unused,
                uncounted = done.first != null,
            )
        }

    /** What [account] had in each day, month or year that it moved something in, oldest first, in each asset or in [asset]. */
    suspend fun periods(
        account: AccountKey,
        by: PeriodLength,
        asset: AssetKey? = null,
    ): List<AccountPeriod> =
        database.transactionWithResult {
            val queries = database.read.accountPagesQueries
            val assets = assets()
            val legs =
                when (account) {
                    is AccountKey.Linked -> {
                        queries.accountCountedLegs(account.id).awaitAsList().map(MovedMapper::map)
                    }

                    is AccountKey.Named -> {
                        queries.unlinkedCountedLegs(account.name).awaitAsList().map(UnlinkedMovedMapper::map)
                    }

                    is AccountKey.Comparison -> {
                        emptyList()
                    }
                }
            legs
                .filter { asset == null || assetKey(it.assetId, it.asset) == asset }
                .groupBy { it.date.take(by.characters) to assetKey(it.assetId, it.asset) }
                .map { [key, moved] ->
                    val [start, _] = key
                    AccountPeriod(
                        start,
                        assets.name(moved.first().assetId, moved.first().asset),
                        moved.filter { it.amount > BigDecimal.ZERO }.fold(BigDecimal.ZERO) { sum, moved -> sum + moved.amount },
                        moved.filter { it.amount < BigDecimal.ZERO }.fold(BigDecimal.ZERO) { sum, moved -> sum - moved.amount },
                        moved.map { it.transaction }.distinct().size,
                    )
                }.sortedWith(compareBy({ it.start }, { it.asset.symbol }))
        }

    private class Moved(
        val date: String,
        val assetId: Long?,
        val asset: String,
        val amount: BigDecimal,
        val transaction: Long,
    )

    private class Activity(
        val first: String?,
        val last: String?,
        val payments: Long,
    )

    private object MovedMapper : ObjectMappie<AccountCountedLegs, Moved>() {
        override fun map(from: AccountCountedLegs): Moved =
            mapping {
                Moved::transaction fromProperty AccountCountedLegs::transaction_id
            }

        fun amount(text: String): BigDecimal = BigDecimal(text)
    }

    private object UnlinkedMovedMapper : ObjectMappie<UnlinkedCountedLegs, Moved>() {
        override fun map(from: UnlinkedCountedLegs): Moved =
            mapping {
                Moved::transaction fromProperty UnlinkedCountedLegs::transaction_id
            }

        fun amount(text: String): BigDecimal = BigDecimal(text)
    }

    private object AccountActivityMapper : ObjectMappie<AccountActivity, Activity>()

    private object ActivityOfAccountMapper : ObjectMappie<ActivityOfAccount, Activity>()

    /** What every entry needs, apart from what the account holds. */
    private class Context(
        val merges: Map<Long, Long>,
        val linked: Map<Long, String>,
        val names: Map<Long, List<String>>,
        val identifiers: Map<Long, List<Identifier>>,
        val people: List<PersonName>,
        val owners: Map<Long, List<Long>>,
        val own: Set<Long>,
        val fees: Map<Long, Long>,
        val idle: Set<Long>,
        val removedOnly: Set<Long>,
        val locations: Map<Long, String>,
        val told: Map<Long, String>,
        val assets: Assets,
    ) {
        private val peopleById = people.associateBy { it.id }

        fun survivor(id: Long): Long = survivor(id, merges)

        fun name(id: Long) = AccountName(AccountKey.Linked(id), linked.getValue(id), told[id].orEmpty())

        fun entry(
            account: AccountName,
            held: List<Amount>,
            activity: Activity?,
            deletable: Boolean,
            uncounted: Boolean,
        ): AccountEntry {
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
                own = id in own,
                onlyUncounted = held.isEmpty() && uncounted,
                feeAccount = fees[id]?.let(::name),
                location = locations[id],
                firstDate = activity?.first,
                lastDate = activity?.last,
                payments = activity?.payments ?: 0,
                deletable = deletable,
            )
        }
    }

    private suspend fun context(): Context {
        val queries = database.read.queriesQueries
        val merges =
            database.read.entitiesQueries
                .activeMerges()
                .awaitAsList()
                .associate { it.entity_id to it.into_entity_id }

        fun survivor(id: Long): Long = survivor(id, merges)

        val linked = queries.allAccountNames().awaitAsList().associate { it.id to it.name }
        val names = queries.everyName().awaitAsList().groupBy({ survivor(it.entity_id) }, { it.name })
        val identifiers =
            queries.everyIdentifier().awaitAsList().groupBy(
                { survivor(it.entity_id) },
                EveryIdentifierMapper::map,
            )
        val people =
            queries
                .everyPerson()
                .awaitAsList()
                .filter { it.id !in merges }
                .map(PersonNameMapper::map)
        val owners =
            queries.everyOwner().awaitAsList().groupBy({ survivor(it.account_id) }, { survivor(it.person_id) })
        val calendars =
            database.read.settingsQueries
                .holidayCalendars()
                .awaitAsList()
                .associate { it.id to it.name }
        return Context(
            merges,
            linked,
            names,
            identifiers,
            people,
            owners,
            ownAccounts(database),
            database.feeAccountsInForce(),
            database.read.entitiesQueries
                .idleFeeAccounts()
                .awaitAsList()
                .toSet(),
            database.read.entitiesQueries
                .removedOnlyAccounts()
                .awaitAsList()
                .toSet(),
            database.accountLocationsInForce().mapValues { calendars.getValue(it.value) },
            toldApart(database),
            assets(),
        )
    }

    private suspend fun assets(): Assets =
        Assets(
            database.read.queriesQueries
                .everyAsset()
                .awaitAsList()
                .associate {
                    it.id to
                        AssetName(
                            AssetKey.Linked(it.id),
                            it.symbol,
                            it.kind.ifEmpty { null },
                            it.decimals.takeIf { decimals -> decimals >= 0 }?.toInt(),
                        )
                },
        )

    private class Assets(
        private val known: Map<Long, AssetName>,
    ) {
        fun name(
            id: Long?,
            symbol: String,
        ): AssetName = id?.let(known::get) ?: AssetName(assetKey(id, symbol), symbol)
    }

    /** What each account holds, added up here because SQLite can't add decimal text exactly. */
    private suspend fun balances(assets: Assets): Map<AccountKey, List<Amount>> {
        val totals = mutableMapOf<Pair<AccountKey, AssetKey>, BigDecimal>()
        val names = mutableMapOf<AssetKey, AssetName>()
        for (leg in database.read.queriesQueries
            .countedHoldings()
            .awaitAsList()) {
            val key = assetKey(leg.asset_id, leg.asset)
            if (key !in names) names[key] = assets.name(leg.asset_id, leg.asset)
            val holding = accountKey(leg.account_id, leg.account) to key
            totals[holding] = (totals[holding] ?: BigDecimal.ZERO) + BigDecimal(leg.amount)
        }
        return totals.entries
            .groupBy({ it.key.first }, { Amount(names.getValue(it.key.second), it.value) })
            .mapValues { [_, amounts] -> amounts.sortedBy { it.asset.symbol } }
    }
}

/**
 * The accounts that are ours (accounts.md, "Which accounts are ours"): those with a statement of their own, those that a
 * person said the owner of, and those owned by a favourite or by somebody who also owns one with a statement. A payment
 * that names a friend doesn't make the friend's account ours, though it says who owns it.
 */
internal suspend fun ownAccounts(database: LedgerDatabase): Set<Long> {
    val merges = merges(database)
    val queries = database.read.queriesQueries
    val stated = queries.accountsWithStatements().awaitAsList().mapTo(mutableSetOf()) { survivor(it, merges) }
    val said =
        database.read.accountPagesQueries
            .accountsOwnedByTypedFact()
            .awaitAsList()
            .mapTo(mutableSetOf()) { survivor(it, merges) }
    val owners = queries.everyOwner().awaitAsList().map { survivor(it.account_id, merges) to survivor(it.person_id, merges) }
    val mine =
        queries
            .everyPerson()
            .awaitAsList()
            .filter { it.favourite }
            .mapTo(mutableSetOf()) { survivor(it.id, merges) }
    owners.filter { it.first in stated }.forEach { mine += it.second }
    return stated + said + owners.filter { it.second in mine }.map { it.first }
}

/** [ownAccounts] of these accounts only, without reading every statement. */
internal suspend fun ownAccountsAmong(
    database: LedgerDatabase,
    accounts: Set<Long>,
): Set<Long> {
    val merges = merges(database)
    val queries = database.read.queriesQueries
    // A line can still name an account that was merged into one of these.
    val named = accounts + merges.keys.filter { survivor(it, merges) in accounts }
    val stated =
        named
            .chunked(IN_LIMIT)
            .flatMap {
                database.read.transactionsQueries
                    .accountsWithStatementsAmong(it)
                    .awaitAsList()
            }
    return (queries.everyOwner().awaitAsList().map { it.account_id } + stated)
        .mapTo(mutableSetOf()) { survivor(it, merges) }
        .intersect(accounts)
}

/** The accounts that any of these people own. */
internal suspend fun accountsOwnedBy(
    database: LedgerDatabase,
    people: Set<Long>,
): Set<Long> {
    val merges = merges(database)
    val owners = people + merges.keys.filter { survivor(it, merges) in people }
    return database.read.queriesQueries
        .everyOwner()
        .awaitAsList()
        .filter { it.person_id in owners }
        .mapTo(mutableSetOf()) { survivor(it.account_id, merges) }
}

internal suspend fun merges(database: LedgerDatabase): Map<Long, Long> =
    database.read.entitiesQueries
        .activeMerges()
        .awaitAsList()
        .associate { it.entity_id to it.into_entity_id }

internal fun survivor(
    id: Long,
    merges: Map<Long, Long>,
): Long = generateSequence(id) { merges[it] }.take(merges.size + 1).last()
