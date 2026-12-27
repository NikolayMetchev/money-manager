package com.moneymanager.presenter.spending

import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.query.CategoryName
import com.moneymanager.query.UNIDENTIFIED_ACCOUNT
import com.moneymanager.query.UnexplainedGroup
import com.moneymanager.query.UnexplainedPayment

/** How the groups of payments without a category are ordered. */
enum class GroupOrder(
    val label: String,
) {
    MOST("Most often"),
    NAME("Name"),
    AMOUNT("Amount"),
}

data class PaymentLine(
    val transaction: Long,
    val record: Long,
    val date: String,
    val description: String,
    val amount: Figure,
    /** Money came in from an account that was paid before, so its purchase can be looked for. */
    val findsPurchase: Boolean = false,
)

data class PaymentGroup(
    /** Tells the groups apart. */
    val key: String,
    val name: String,
    val count: Int,
    /** One for each currency, the default first. */
    val totals: List<Figure>,
    val suggestion: CategoryName?,
    /** Who calls it the name of the suggestion, or null if it is what an earlier payment was given. */
    val accordingTo: String?,
    /** Such as "Monzo says: Shopping", or null where no bank says or the suggestion already does. */
    val bankSays: String?,
    /** Nobody has said where this went, so its payments have nothing in common. */
    val unidentified: Boolean,
    val payments: List<PaymentLine>,
)

data class UncategorisedModel(
    val count: Int,
    val totals: List<Figure>,
    val groups: List<PaymentGroup>,
    val suggested: List<PaymentGroup>,
)

/** The payments without a category, read once and shown either way round and in any order. */
class Uncategorised internal constructor(
    private val groups: List<UnexplainedGroup>,
    private val defaultCurrency: String?,
) {
    fun model(
        wentOut: Boolean,
        order: GroupOrder,
    ): UncategorisedModel {
        val wanted = groups.filter { it.wentOut == wentOut }
        val assets = assetOrder(wanted.flatMap { it.payments })
        val sorted =
            when (order) {
                GroupOrder.MOST -> {
                    wanted.sortedWith(compareByDescending<UnexplainedGroup> { it.payments.size }.thenBy { it.name() })
                }

                GroupOrder.NAME -> {
                    wanted.sortedBy { it.name() }
                }

                GroupOrder.AMOUNT -> {
                    val first = assets.firstOrNull()?.key
                    wanted.sortedByDescending { group -> group.payments.filter { it.asset.key == first }.total { it.amount } }
                }
            }
        val models = sorted.map { model(it, assets) }
        val payments = wanted.flatMap { it.payments }
        return UncategorisedModel(
            payments.size,
            totals(payments, assets),
            models,
            models.filter { it.suggestion != null && !it.unidentified },
        )
    }

    private fun UnexplainedGroup.name() = account.name.lowercase()

    private fun assetOrder(payments: List<UnexplainedPayment>): List<AssetName> {
        val counts = payments.groupingBy { it.asset }.eachCount()
        return counts.keys.sortedWith(
            compareByDescending<AssetName> { it.symbol == defaultCurrency }.thenByDescending { counts.getValue(it) }.thenBy { it.symbol },
        )
    }

    private fun totals(
        payments: List<UnexplainedPayment>,
        assets: List<AssetName>,
    ): List<Figure> {
        val sums = payments.groupBy { it.asset }
        return assets.mapNotNull { asset -> sums[asset]?.let { asset.written(it.total { payment -> payment.amount }, Signs.NONE) } }
    }

    private fun model(
        group: UnexplainedGroup,
        assets: List<AssetName>,
    ): PaymentGroup {
        val unidentified = group.account.key == AccountKey.Named(UNIDENTIFIED_ACCOUNT)
        val bank = group.bank?.takeUnless { unidentified }
        val suggestion = group.suggestion ?: bank?.category
        val accordingTo = bank?.saidBy?.takeIf { group.suggestion == null && bank.category != null }
        val says = bank?.takeIf { accordingTo == null && (it.category == null || it.category?.id != group.suggestion?.id) }
        return PaymentGroup(
            "${group.wentOut} ${group.account.key}",
            group.account.name,
            group.payments.size,
            totals(group.payments, assets),
            suggestion.takeUnless { unidentified },
            accordingTo,
            says?.let { "${it.saidBy} says: ${it.words}" },
            unidentified,
            group.payments.map {
                PaymentLine(
                    it.transaction,
                    it.record,
                    dateText(it.date),
                    it.description,
                    it.asset.written(it.amount, Signs.NONE),
                    it.paidBefore,
                )
            },
        )
    }
}
