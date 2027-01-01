package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.transactions.PaymentForm
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** The other side of what an account held before its first file. */
const val BEFORE_FIRST_FILE = "Before the first file"

/** A payment that a person typed for what an account held before its first file, by the asset. */
internal data class TypedOpening(
    val asset: AssetKey,
    val source: SourceKey,
)

/**
 * What a statement is away from the payments from the start: the form that puts it right, and what a person added before if
 * that is now too much.
 */
internal fun openingLines(
    entry: AccountEntry,
    checks: List<BalanceCheck>,
    before: Long?,
    added: List<TypedOpening>,
): List<Said> {
    val account = (entry.account.key as? AccountKey.Linked)?.id ?: return emptyList()
    val first = entry.firstDate?.let(LocalDate::parse) ?: return emptyList()
    return checks.mapNotNull { check ->
        val opening = check.opening?.takeIf { it.compareTo(BigDecimal.ZERO) != 0 } ?: return@mapNotNull null
        val asset = entry.balances.firstOrNull { it.asset.symbol == check.asset }?.asset ?: return@mapNotNull null
        val amount = written(opening.abs(), asset, Signs.NONE).toString()
        val typed = added.firstOrNull { it.asset == asset.key }
        if (typed != null) {
            return@mapNotNull Said(
                Standing.DIFFERS,
                "What you added for before the first file no longer fits: the statements are $amount away from it",
                listOf(Remedy.RemoveOpening(typed.source)),
            )
        }
        val held = if (opening < BigDecimal.ZERO) "it owed that" else "it held that"
        val other = before?.let { FormAccount.Known(it, BEFORE_FIRST_FILE) } ?: FormAccount.Typed(BEFORE_FIRST_FILE)
        val own = FormAccount.Known(account, entry.account.name)
        val into = opening > BigDecimal.ZERO
        val form =
            PaymentForm(date = first.minus(DatePeriod(days = 1)).toString(), description = "Held before the first file")
                .from(if (into) other else own)
                .to(if (into) own else other)
                .amount(opening.abs().toString())
                .asset((asset.key as? AssetKey.Linked)?.id)
        Said(
            Standing.UNEXPLAINED,
            "$amount is unreconciled, unless $held before ${dayText(first.toString())}, the first payment here",
            listOf(Remedy.AddOpening(form)),
        )
    }
}
