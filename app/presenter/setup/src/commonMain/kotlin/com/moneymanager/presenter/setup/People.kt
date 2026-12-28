package com.moneymanager.presenter.setup

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.Said
import com.moneymanager.domain.model.setup.PersonDetail
import com.moneymanager.domain.model.setup.PersonEntry
import com.moneymanager.domain.model.setup.PersonPayment
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.assetOrder
import com.moneymanager.presenter.accounts.counted
import com.moneymanager.presenter.accounts.dayOfMonth
import com.moneymanager.presenter.accounts.dayText
import com.moneymanager.presenter.accounts.written
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.why.FactSource
import com.moneymanager.presenter.why.according
import com.moneymanager.presenter.why.sourcesOf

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
    /** What names them and says what they own, each with its sources. */
    val why: List<NameLine>,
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
    /** Each source that says it, to open at the place. */
    val sources: List<FactSource> = emptyList(),
)

/** A detail that a person typed, such as the branch. */
data class DetailLine(
    val name: String,
    val value: String,
)

/** Who says the name that something is shown by, or that a person chose it. */
internal fun shownAs(
    chosen: Boolean,
    said: Said,
): String = if (chosen) "Chosen by you" else according(said)

internal fun personPage(
    detail: PersonDetail,
    defaultCurrency: String?,
): PersonPage {
    val ours = detail.accounts.filter { it.own }
    val why =
        listOf(NameLine(detail.name, "Shown as", shownAs(detail.nameChosen, detail.shownName), null, sourcesOf(detail.shownName))) +
            detail.accounts.mapNotNull { entry ->
                val said = detail.owned[(entry.account.key as AccountKey.Linked).id] ?: return@mapNotNull null
                NameLine(entry.account.name, "Theirs", according(said), null, sourcesOf(said))
            }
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
        detail.names.map { NameLine(it.name, "Name", according(it.said), TypedFact.Name(it.name), sourcesOf(it.said)) },
        detail.details.map { DetailLine(it.type, it.value) },
        detail.accounts.map { account(it, detail.id) },
        why,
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
