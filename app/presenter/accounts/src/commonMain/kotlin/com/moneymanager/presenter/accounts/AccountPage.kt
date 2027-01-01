package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.dates.monthName
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountPeriod
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.importengineapi.AccountSuggestion
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.importengineapi.SameAccountReason
import com.moneymanager.importer.AccountWorth
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.transactions.PaymentForm
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** Something that can be done about a line of the verdict. The screen says how. */
sealed interface Remedy {
    data class Merge(
        val with: Long,
    ) : Remedy

    /** Opens the form with what the account held before its first file, filled in. */
    data class AddOpening(
        val form: PaymentForm,
    ) : Remedy

    /** Removes what a person added for before the first file. */
    data class RemoveOpening(
        val source: SourceKey,
    ) : Remedy

    data class NotSame(
        val other: Long,
    ) : Remedy

    data object SayWhose : Remedy

    /** The questions about this account, in To do. */
    data object SeeToDo : Remedy

    /** Where the statement balances of one asset stop agreeing, in Checks. */
    data class SeeCheck(
        val name: String,
        val asset: String,
    ) : Remedy
}

data class Said(
    val standing: Standing,
    val says: String,
    val remedies: List<Remedy> = emptyList(),
)

/** One year of what was paid to a shop or a friend, or got from them, in one asset. */
data class YearPaid(
    val year: String,
    val amount: Figure,
    /** What it is as a part of the largest year, to draw it. */
    val part: Float,
    val months: List<Pair<String, Figure>>,
)

/** What was paid to an account that isn't ours, less what it gave back: or the other way round, if it gave more. */
data class Paid(
    val title: String,
    val total: Figure,
    val years: List<YearPaid>,
)

/** What an account is said to be worth, beside what was paid into it. */
data class Worth(
    val paidIn: Figure,
    val worth: Figure,
    val says: String,
    val older: List<String>,
)

data class AccountPage(
    val account: Long,
    val title: String,
    val facts: List<String>,
    val ours: Boolean,
    /** What it holds, if it is ours: of many assets only the first. */
    val balances: List<Figure>,
    /** Of an account of ours that holds many assets, or once did. */
    val holdings: Holdings,
    val after: String,
    val verdict: List<Said>,
    val worth: List<Worth>,
    val paid: List<Paid>,
    val assets: List<AssetName>,
    val payments: Long,
    val uncounted: Int,
    val orders: Int,
    val deletable: Boolean,
)

/** What was read for the page of an account. */
internal class AccountRead(
    val entry: AccountEntry,
    val account: Long,
    val checks: List<BalanceCheck>,
    val worths: List<AccountWorth>,
    /** What could be the same account, with its name. */
    val same: List<Pair<AccountSuggestion, String>>,
    val months: List<AccountPeriod>,
    val uncounted: Int,
    val orders: Int,
    /** The account that stands for where money was before the first files, if there is one. */
    val before: Long?,
    val added: List<TypedOpening>,
)

internal fun accountPage(
    read: AccountRead,
    defaultCurrency: String?,
): AccountPage {
    val entry = read.entry
    val balances = entry.balances.ordered(defaultCurrency)
    val assets = balances.map { it.asset }
    val facts =
        listOfNotNull(
            entry.account.told.ifEmpty { null },
            entry.owners.takeIf { it.isNotEmpty() }?.joinToString(" and ") { it.name },
            entry.location,
        )
    return AccountPage(
        read.account,
        entry.account.name,
        facts,
        entry.own,
        if (entry.own) answered(balances) else emptyList(),
        if (entry.own) holdings(balances, read.checks) else Holdings(emptyList(), emptyList(), emptyList()),
        entry.lastDate?.let { "After ${dayText(it)}" }.orEmpty(),
        verdict(read),
        read.worths.map { worthOf(it, assets) },
        if (entry.own) emptyList() else paid(read.months, defaultCurrency),
        assets,
        entry.payments,
        read.uncounted,
        read.orders,
        entry.deletable,
    )
}

private fun verdict(read: AccountRead): List<Said> {
    val entry = read.entry
    val checks = read.checks
    val same = read.same
    val uncounted = read.uncounted
    val lines = mutableListOf<Said>()
    val assets = entry.balances.associate { it.asset.symbol to it.asset }

    fun asset(symbol: String) =
        assets[symbol] ?: entry.balances
            .firstOrNull()
            ?.asset
            ?.copy(symbol = symbol, decimals = null)

    fun amount(
        value: BigDecimal,
        symbol: String,
    ): String = asset(symbol)?.let { written(value, it, Signs.NONE).toString() } ?: "$value $symbol"

    if (uncounted > 0) {
        lines +=
            Said(
                Standing.UNEXPLAINED,
                "${counted(uncounted.toLong(), "payment")} of it aren't counted yet",
                listOf(Remedy.SeeToDo),
            )
    }
    var opening = emptyList<Said>()
    if (entry.own) {
        for (check in checks) {
            val last = check.breaks.lastOrNull()
            if (last != null) {
                val change = last.change
                val way = if (change < BigDecimal.ZERO) "gone out" else "come in"
                lines +=
                    Said(
                        Standing.DIFFERS,
                        "It agreed until ${dateText(dayOf(last.after.time))}. By ${dateText(dayOf(last.at.time))}, " +
                            "${amount(change.abs(), check.asset)} more has $way than the payments here say",
                        listOf(Remedy.SeeCheck(check.account, check.asset)),
                    )
            }
        }
        opening = openingLines(entry, checks, read.before, read.added)
        lines += opening
    }
    if (entry.own && entry.owners.isEmpty()) {
        lines +=
            Said(
                Standing.UNEXPLAINED,
                "Whose is it? It is left out when you filter by person",
                listOf(Remedy.SayWhose),
            )
    }
    for ([suggestion, name] in same) {
        val own = (entry.account.key as AccountKey.Linked).id
        val other = if (suggestion.first == own) suggestion.second else suggestion.first
        val why =
            when (suggestion.reason) {
                SameAccountReason.KEEP_MATCHING -> "their payments keep matching"
                SameAccountReason.NEARLY_SAME_NAME -> "their names are nearly the same"
            }
        lines +=
            Said(
                Standing.UNEXPLAINED,
                "$name could be this account too: $why",
                listOf(Remedy.Merge(other), Remedy.NotSame(other)),
            )
    }
    if (entry.onlyUncounted) lines += Said(Standing.NOT_CHECKED, "Nothing counts yet: its payments didn't happen")
    // With one asset, what is unreconciled is all there is to say, and the line about before the first payment says it.
    val saidAlready = opening.isNotEmpty() && checks.singleOrNull()?.let { it.breaks.isEmpty() && it.unreconciled != null } == true
    if (entry.own && !saidAlready) lines += agreement(checks, ::amount)
    return lines
}

private fun agreement(
    checks: List<BalanceCheck>,
    amount: (BigDecimal, String) -> String,
): Said {
    if (checks.isEmpty()) return Said(Standing.NOT_CHECKED, "No statement says what it holds")
    val good = checks.filter { it.agrees }
    val only = checks.singleOrNull()
    val open = only?.takeIf { it.breaks.isEmpty() }?.unreconciled
    return when {
        open != null -> {
            val date = dateText(dayOf(only.points.last().time))
            Said(Standing.UNEXPLAINED, "${amount(open.abs(), only.asset)} unreconciled with the statement of $date")
        }

        checks.size > 1 -> {
            val standing = if (good.size == checks.size) Standing.AGREES else Standing.NOT_CHECKED
            Said(standing, "${good.size} of ${checks.size} assets agree with the statements")
        }

        good.isEmpty() -> {
            Said(
                Standing.NOT_CHECKED,
                "The newest statement is of ${dateText(
                    dayOf(
                        checks
                            .single()
                            .points
                            .last()
                            .time,
                    ),
                )}",
            )
        }

        else -> {
            Said(
                Standing.AGREES,
                "Agrees with the statement of ${dateText(
                    dayOf(
                        good
                            .single()
                            .points
                            .last()
                            .time,
                    ),
                )}",
            )
        }
    }
}

private fun worthOf(
    worth: AccountWorth,
    assets: List<AssetName>,
): Worth {
    val asset = assets.firstOrNull { it.symbol == worth.asset } ?: AssetName(AssetKey.Named(worth.asset), worth.asset)
    val newest = worth.newest

    fun line(
        amount: BigDecimal,
        time: Instant,
        typed: Boolean,
    ) = "${written(amount, asset)} on ${dateText(dayOf(time))}, according to ${if (typed) "you" else "a source"}"
    return Worth(
        written(newest.paidIn, asset),
        written(newest.worth, asset),
        "Worth on ${dateText(dayOf(newest.time))}, according to ${if (newest.typed != null) "you" else "a source"}",
        worth.history.map { line(it.worth, it.time, it.typed != null) },
    )
}

/** What was paid in each year and month, in each asset. For a shop, what it got is what came into its account. */
private fun paid(
    months: List<AccountPeriod>,
    defaultCurrency: String?,
): List<Paid> {
    val order = assetOrder(defaultCurrency)
    return months
        .groupBy { it.asset.key }
        .values
        .sortedWith { a, b -> order.compare(a.first().asset, b.first().asset) }
        .map { periods ->
            val asset = periods.first().asset
            // The other account's side: what came into it was paid to it.
            val net = periods.fold(BigDecimal.ZERO) { sum, period -> sum + period.cameIn - period.wentOut }
            val got = net < BigDecimal.ZERO

            fun toward(period: AccountPeriod) = if (got) period.wentOut - period.cameIn else period.cameIn - period.wentOut
            val years =
                periods.groupBy { it.start.take(4) }.mapValues { [_, inYear] ->
                    inYear.fold(BigDecimal.ZERO) { sum, period -> sum + toward(period) }
                }
            val most = years.values.maxOf { it.abs() }
            Paid(
                if (got) "Paid to you" else "Paid there",
                written(net.abs(), asset),
                years.entries.sortedByDescending { it.key }.map { [year, amount] ->
                    YearPaid(
                        year,
                        written(amount, asset),
                        if (most.compareTo(BigDecimal.ZERO) == 0) 0f else (amount.abs().toString().toFloat() / most.toString().toFloat()),
                        periods
                            .filter { it.start.startsWith(year) }
                            .sortedByDescending { it.start }
                            .map { monthName(LocalDate.parse("${it.start}-01").month) to written(toward(it), asset) },
                    )
                },
            )
        }
}
