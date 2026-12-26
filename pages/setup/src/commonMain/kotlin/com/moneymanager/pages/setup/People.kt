package com.moneymanager.pages.setup

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.queries.AccountEntry
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.Amount
import com.moneymanager.core.queries.PersonDetail
import com.moneymanager.core.queries.PersonEntry
import com.moneymanager.core.queries.PersonPayment
import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.accounts.assetOrder
import com.moneymanager.pages.accounts.counted
import com.moneymanager.pages.accounts.dayOfMonth
import com.moneymanager.pages.accounts.dayText
import com.moneymanager.pages.accounts.written
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Signs

data class PersonRow(
    val id: Long,
    val name: String,
    val favourite: Boolean,
    val accounts: String,
)

internal fun personRows(people: List<PersonEntry>): List<PersonRow> =
    people.map { PersonRow(it.id, it.name, it.favourite, counted(it.accounts.size.toLong(), "account")) }

data class TheirAccount(
    val account: Long,
    val name: String,
    /** What tells it from others, and whose it is besides. */
    val about: String,
    val amounts: List<Figure>,
    val ref: PageRef,
)

data class PaymentLine(
    val date: String,
    /** Who paid whom. */
    val who: String,
    val description: String,
    val amount: Figure,
    val transaction: Long,
)

data class PaymentYear(
    val year: String,
    val paid: List<Figure>,
    val received: List<Figure>,
    val payments: List<PaymentLine>,
)

data class MergedLine(
    val name: String,
    val says: String,
    val decision: Long,
)

data class PersonPage(
    val id: Long,
    val name: String,
    val favourite: Boolean,
    /** The first payment between them and us, or empty. */
    val since: String,
    /** What their own accounts hold. Empty if none of theirs are ours. */
    val held: List<Figure>,
    val paidTo: List<Figure>,
    val received: List<Figure>,
    /** What is so, and worth saying. */
    val verdict: String?,
    /** Other names, and who says them. */
    val names: List<NameLine>,
    val details: List<DetailLine>,
    val accounts: List<TheirAccount>,
    val years: List<PaymentYear>,
    val merged: List<MergedLine>,
    val deletable: Boolean,
)

/** A name or a code, who says it, and what takes it away. */
data class NameLine(
    val value: String,
    val kind: String,
    val says: String,
    val fact: TypedFact?,
)

/** A detail that a person typed, such as the branch. */
data class DetailLine(
    val name: String,
    val value: String,
)

internal fun personPage(
    detail: PersonDetail,
    defaultCurrency: String?,
): PersonPage {
    val ours = detail.accounts.filter { it.own }
    val held =
        ours
            .flatMap { it.balances }
            .groupBy { it.asset.key }
            .values
            .map { amounts -> Amount(amounts.first().asset, amounts.fold(BigDecimal.ZERO) { sum, one -> sum + one.value }) }
            .sortedWith { a, b -> assetOrder(defaultCurrency).compare(a.asset, b.asset) }
            .map { it.written() }
    return PersonPage(
        detail.id,
        detail.name,
        detail.favourite,
        detail.payments
            .lastOrNull()
            ?.let { "Since ${dayText(it.date)}" }
            .orEmpty(),
        held,
        totals(detail.payments.filter { it.amount > BigDecimal.ZERO }, defaultCurrency),
        totals(detail.payments.filter { it.amount < BigDecimal.ZERO }, defaultCurrency),
        "No account is theirs yet".takeIf { detail.accounts.isEmpty() },
        detail.names.map { NameLine(it.name, "Name", according(it.said), TypedFact.Name(it.name)) },
        detail.details.map { DetailLine(it.type, it.value) },
        detail.accounts.map { account(it, detail.id) },
        detail.payments
            .groupBy { it.date.take(YEAR_LENGTH) }
            .map { [year, payments] ->
                PaymentYear(
                    year,
                    totals(payments.filter { it.amount > BigDecimal.ZERO }, defaultCurrency),
                    totals(payments.filter { it.amount < BigDecimal.ZERO }, defaultCurrency),
                    payments.map { line(it) },
                )
            }.sortedByDescending { it.year },
        detail.merged.map { MergedLine(it.name, "Merged on ${dayText(it.at.take(DAY_LENGTH))}", it.decision) },
        detail.deletable,
    )
}

/** What was paid or received in each asset, without signs: the words beside them say which way. */
private fun totals(
    payments: List<PersonPayment>,
    defaultCurrency: String?,
): List<Figure> =
    payments
        .groupBy { it.asset.key }
        .values
        .map { one -> one.first().asset to one.fold(BigDecimal.ZERO) { sum, payment -> sum + payment.amount.abs() } }
        .sortedWith { a, b -> assetOrder(defaultCurrency).compare(a.first, b.first) }
        .map { [asset, total] -> written(total, asset, Signs.NONE) }

private fun line(payment: PersonPayment): PaymentLine =
    PaymentLine(
        dayOfMonth(payment.date),
        "${payment.from} → ${payment.to}",
        payment.description,
        // For us: what we paid them went out.
        written(-payment.amount, payment.asset, Signs.CHANGE),
        payment.transaction,
    )

private fun account(
    entry: AccountEntry,
    person: Long,
): TheirAccount {
    val id = (entry.account.key as AccountKey.Linked).id
    val others = entry.owners.filter { it.id != person }
    val about =
        listOfNotNull(
            entry.account.told.ifEmpty { null },
            others.takeIf { it.isNotEmpty() }?.let { "also ${it.joinToString(" and ") { owner -> owner.name }}" },
            "no statement says what it holds".takeIf { !entry.own },
        ).joinToString("  ·  ")
    return TheirAccount(
        id,
        entry.account.name,
        about,
        if (entry.own) entry.balances.map { it.written() } else emptyList(),
        AccountRef(id),
    )
}
