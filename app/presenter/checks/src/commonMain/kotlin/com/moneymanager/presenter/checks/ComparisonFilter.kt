package com.moneymanager.presenter.checks

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.figure
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.reconciliation.ComparedLeg
import kotlinx.datetime.LocalDate

/** Which events of a comparison are shown. Dates and amounts include both ends, and amounts are without a sign. */
data class ComparisonFilter(
    val account: Long? = null,
    val asset: Long? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val atLeast: BigDecimal? = null,
    val atMost: BigDecimal? = null,
) {
    val narrows: Boolean get() = this != ComparisonFilter()

    internal fun matches(
        account: Long?,
        asset: Long?,
        day: LocalDate,
        amount: BigDecimal,
    ): Boolean =
        (this.account == null || account == this.account) &&
            (this.asset == null || asset == this.asset) &&
            (from == null || day >= from) &&
            (to == null || day <= to) &&
            (atLeast == null || amount.abs() >= atLeast) &&
            (atMost == null || amount.abs() <= atMost)

    internal fun matches(leg: ComparedLeg): Boolean = matches(leg.group, leg.asset, dayOf(leg.time), leg.amount)
}

/** A bound that what is typed could mean, with the filter that it gives. */
data class FilterOffer(
    val label: String,
    val filter: ComparisonFilter,
)

/** What a person who types [text] could be narrowing [filter] to: a day is a first or last one, a number a bound. */
fun filterOffers(
    filter: ComparisonFilter,
    text: String,
    today: LocalDate,
): List<FilterOffer> {
    val day = typedDate(text, today)
    return listOfNotNull(
        day?.let { FilterOffer("From ${dateText(it)}", filter.copy(from = it)) },
        day?.let { FilterOffer("Up to ${dateText(it)}", filter.copy(to = it)) },
    ) + amountOffers(filter, text)
}

fun amountOffers(
    filter: ComparisonFilter,
    text: String,
): List<FilterOffer> {
    val amount = (typedAmount(text) as? TypedAmount.Amount)?.value
    return listOfNotNull(
        amount?.let { FilterOffer("At least ${figure(it, "").number}", filter.copy(atLeast = it)) },
        amount?.let { FilterOffer("At most ${figure(it, "").number}", filter.copy(atMost = it)) },
    )
}

/** Each bound of [filter] as it is said, with what is left without it. The accounts and assets are by their names. */
fun filterSays(
    filter: ComparisonFilter,
    accounts: List<AccountPick>,
    assets: List<AccountPick>,
): List<FilterOffer> =
    listOfNotNull(
        filter.account?.let { id -> FilterOffer(accounts.firstOrNull { it.id == id }?.name.orEmpty(), filter.copy(account = null)) },
        filter.asset?.let { id -> FilterOffer(assets.firstOrNull { it.id == id }?.name.orEmpty(), filter.copy(asset = null)) },
        filter.from?.let { FilterOffer("From ${dateText(it)}", filter.copy(from = null)) },
        filter.to?.let { FilterOffer("Up to ${dateText(it)}", filter.copy(to = null)) },
        filter.atLeast?.let { FilterOffer("At least ${figure(it, "").number}", filter.copy(atLeast = null)) },
        filter.atMost?.let { FilterOffer("At most ${figure(it, "").number}", filter.copy(atMost = null)) },
    )
