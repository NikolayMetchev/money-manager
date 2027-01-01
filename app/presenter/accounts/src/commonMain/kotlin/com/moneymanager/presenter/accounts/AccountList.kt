package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountSnapshot
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.matchesQuery
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** A row of the list of accounts. */
data class AccountItem(
    val ref: PageRef,
    val name: String,
    val told: String,
    val amounts: List<Figure>,
    /** The assets it holds besides those shown. */
    val more: Int,
    /** What it holds of each asset. */
    val balances: Map<AssetKey, Figure>,
    val standing: Standing?,
    val says: String,
    /** Every name, number and owner, for finding it. */
    val findable: String,
    /** What else it has been called, old names among them. */
    val alsoCalled: List<String> = emptyList(),
    val numbers: List<Identifier> = emptyList(),
) {
    fun matches(query: String): Boolean = matchesQuery(query, findable) || numbers.any { it.isFoundBy(query) }
}

/** Whether [words] are in this number, however the two are spaced or hyphenated. */
fun Identifier.isFoundBy(words: String): Boolean {
    val typed = words.squashed()
    return value.contains(words.trim(), ignoreCase = true) ||
        (typed.isNotEmpty() && value.squashed().contains(typed, ignoreCase = true))
}

private fun String.squashed(): String = filterNot { it.isWhitespace() || it == '-' }

/** One asset of the accounts shown added up. */
data class Total(
    val asset: AssetKey,
    val amount: Figure,
)

data class AccountGroup(
    val title: String,
    val accounts: List<AccountItem>,
)

data class AccountList(
    val groups: List<AccountGroup>,
    /** Each asset of the accounts shown added up by itself, the first ones shown by the list and all of them on asking. */
    val together: List<Total>,
    /** Empty, with no payment for a year. */
    val empty: List<AccountItem>,
    /** Ours, with nothing in them and nothing that needs them. */
    val unused: List<AccountItem>,
    /** Shops, friends and everything else that isn't ours: found only by looking for them. */
    val others: List<AccountItem>,
    val ownerless: Int,
    val othersOwned: Int,
) {
    val isEmpty: Boolean get() = groups.isEmpty() && empty.isEmpty() && unused.isEmpty() && others.isEmpty()

    /** Only the accounts that hold [asset], each with that balance alone. */
    fun holding(asset: AssetKey): AccountList {
        fun List<AccountItem>.holding() = mapNotNull { item -> item.balances[asset]?.let { item.copy(amounts = listOf(it), more = 0) } }
        return copy(
            groups = groups.map { it.copy(accounts = it.accounts.holding()) }.filter { it.accounts.isNotEmpty() },
            empty = empty.holding(),
            unused = unused.holding(),
            others = others.holding(),
        )
    }
}

internal const val SHOWN_ASSETS = 3

private const val OWNERLESS = "Whose are these?"

internal fun accountList(
    snapshot: AccountSnapshot,
    checks: List<BalanceCheck>,
    people: Set<Long>,
    favourites: Set<Long>,
    defaultCurrency: String?,
    today: LocalDate,
): AccountList {
    val byAccount = checks.groupBy { it.accountId }
    val accounts = snapshot.accounts.filter { it.comparison == null }

    fun item(entry: AccountEntry): AccountItem {
        val id = (entry.account.key as? AccountKey.Linked)?.id
        val every = entry.balances.ordered(defaultCurrency)
        val balances = every.filter { it.value.compareTo(BigDecimal.ZERO) != 0 }.ifEmpty { every.take(1) }
        val verdict = id?.let { standingOf(byAccount[it].orEmpty(), entry.balances) }
        return AccountItem(
            id?.let(::AccountRef) ?: UnidentifiedRef(entry.account.name),
            entry.account.name,
            entry.account.told,
            balances.take(SHOWN_ASSETS).map { it.written() },
            maxOf(balances.size - SHOWN_ASSETS, 0),
            balances.associate { it.asset.key to it.written() },
            verdict?.first,
            verdict?.second ?: when {
                entry.onlyUncounted -> "Nothing counts yet"
                entry.own -> "No statement"
                else -> ""
            },
            (
                listOf(entry.account.name, entry.account.told) + entry.otherNames + entry.identifiers.map { it.value } +
                    entry.owners.map { it.name }
            ).joinToString(" "),
            entry.otherNames,
            entry.identifiers,
        )
    }

    val ours = accounts.filter { it.own && it.account.key is AccountKey.Linked }
    val selected = if (people.isEmpty()) ours else ours.filter { entry -> entry.owners.any { it.id in people } }
    val yearAgo = today.minus(DatePeriod(years = 1))

    fun isEmpty(entry: AccountEntry) = entry.balances.all { it.value.compareTo(BigDecimal.ZERO) == 0 }

    val unused = selected.filter { it.deletable && it.payments == 0L && it.balances.isEmpty() && !it.onlyUncounted }
    val empty =
        (selected - unused.toSet()).filter { entry ->
            isEmpty(entry) && entry.lastDate?.let { LocalDate.parse(it) < yearAgo } == true
        }
    val listed = selected - unused.toSet() - empty.toSet()
    val groups =
        listed
            .groupBy { entry -> entry.owners.map { it.id }.sorted() }
            .entries
            .sortedWith(
                compareBy(
                    { it.key.isEmpty() },
                    { group -> group.key.none { it in favourites } },
                    {
                        it.value
                            .first()
                            .owners
                            .joinToString { owner -> owner.name }
                    },
                ),
            ).map { [_, members] ->
                val title =
                    members
                        .first()
                        .owners
                        .map { it.name }
                        .sorted()
                        .joinToString(" and ")
                AccountGroup(title.ifEmpty { OWNERLESS }, members.map(::item))
            }
    val totals = linkedMapOf<AssetKey, Amount>()
    for (amount in selected.flatMap { it.balances }) {
        val before = totals[amount.asset.key]
        totals[amount.asset.key] = Amount(amount.asset, (before?.value ?: BigDecimal.ZERO) + amount.value)
    }
    return AccountList(
        groups,
        totals.values
            .filter { it.value.compareTo(BigDecimal.ZERO) != 0 }
            .toList()
            .ordered(defaultCurrency)
            .map { Total(it.asset.key, it.written()) },
        empty.map(::item),
        unused.map(::item),
        accounts.filter { !it.own || it.account.key !is AccountKey.Linked }.map(::item),
        ownerless = if (people.isEmpty()) 0 else ours.count { it.owners.isEmpty() },
        othersOwned =
            if (people.isEmpty()) {
                0
            } else {
                ours.count { entry ->
                    entry.owners.isNotEmpty() && entry.owners.none { it.id in people }
                }
            },
    )
}

/** How far the first statement of [check] is from the payments, with its currency. Null if it isn't away. */
private fun amountAway(
    check: BalanceCheck,
    balances: List<Amount>,
): String? {
    val away = check.unreconciled ?: return null
    val asset = balances.firstOrNull { it.asset.symbol == check.asset }?.asset
    // An account that only a statement names holds no asset of its own to write the amount with.
    return asset?.let { written(away.abs(), it, Signs.NONE).toString() } ?: "${away.abs()} ${check.asset}"
}

/** What a row says of the statements of an account: what is wrong, else up to when they agree. Null without any. */
private fun standingOf(
    checks: List<BalanceCheck>,
    balances: List<Amount>,
): Pair<Standing, String>? {
    if (checks.isEmpty()) return null
    val broken = checks.filter { it.breaks.isNotEmpty() }
    if (broken.isNotEmpty()) {
        val says = if (checks.size == 1) "Doesn't agree with the statements" else "${broken.size} of ${checks.size} don't agree"
        return Standing.DIFFERS to says
    }
    val open = checks.filter { it.unreconciled != null }
    if (open.isNotEmpty()) {
        val says =
            open
                .singleOrNull()
                ?.let { only -> amountAway(only, balances) }
                ?.let { "$it unreconciled" }
                ?: "${open.size} of ${checks.size} unreconciled"
        return Standing.UNEXPLAINED to says
    }
    val newest = checks.maxOf { it.points.last().time }
    return Standing.AGREES to "Agrees to ${dateText(dayOf(newest))}"
}
