package com.moneymanager.presenter.spending

import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.query.TransactionFilter
import kotlinx.datetime.LocalDate

/** The page of a category, for the period and currency that Spending is on, or for the month of [day]. */
data class SpendingCategoryRef(
    val category: Long,
    val day: LocalDate? = null,
) : PageRef

/** The payments without a category, of the period that Spending is on, or of all time. */
data class UncategorisedRef(
    val allTime: Boolean = false,
) : PageRef

data class CurrencyChoice(
    val key: AssetKey,
    val symbol: String,
)

/** One column of a chart. A `bar` is from -1 to 1 of the largest of the chart, below nothing if negative. */
data class Column(
    val period: Period,
    val label: String,
    /** Such as "April 2026". */
    val name: String,
    /** Came in, then went out; only the second on a category. */
    val bars: List<Float>,
    /** The figures of the bars, to say and to list. */
    val figures: List<Figure>,
    val chosen: Boolean,
) {
    /** What a screen reader and a pointer say. */
    fun words(series: List<String>): String = "$name, " + series.zip(figures).joinToString { [what, figure] -> "$what $figure" }
}

data class Chart(
    /** What the chart is, and its largest and smallest. */
    val says: String,
    /** What each bar of a column is, such as "came in". */
    val series: List<String>,
    val columns: List<Column>,
)

/** One category among its siblings. */
data class CategoryRow(
    /** Null for what has no category, and [NOT_SAID] for what was given the parent and no smaller one. */
    val category: Long?,
    val name: String,
    val amount: Figure,
    /** What changed, such as "+32.40" or "same". */
    val change: String,
    /** How long the bar is, from -1 to 1 of the largest. */
    val bar: Float,
    /** Where the bar of the period before ends. */
    val mark: Float,
    /** Such as "after 10.00 refunded". */
    val note: String,
    val children: List<CategoryRow> = emptyList(),
) {
    val opens: PageRef? get() =
        when (category) {
            null -> UncategorisedRef()
            NOT_SAID -> null
            else -> SpendingCategoryRef(category)
        }

    companion object {
        const val NOT_SAID = -1L
    }
}

/** Pay of one employer, under what came in. */
data class PayRowModel(
    val name: String,
    /** What each of our accounts received, such as "2,480.00 net pay, and 120.00 into Pension". */
    val about: String,
    val amount: Figure,
    val change: String,
    /** The transaction of each payslip. */
    val payslips: List<Long>,
)

/** Something that may be missing from the figures, and where it is seen to. */
data class MissingRow(
    val words: String,
    /** The account, or null for payments that aren't counted yet. */
    val account: Long?,
)

data class SpendingOverview(
    val period: Period,
    val currencies: List<CurrencyChoice>,
    val currency: CurrencyChoice?,
    val cameIn: Figure?,
    val wentOut: Figure?,
    val left: Figure?,
    /** Such as "than March". */
    val than: String,
    val soFar: String?,
    val chart: Chart?,
    val went: List<CategoryRow>,
    val came: List<CategoryRow>,
    val pay: List<PayRowModel>,
    val missing: List<MissingRow>,
    val leftOut: List<String>,
    /** No payment at all, ever. */
    val nothingAdded: Boolean,
    /** Set when the period has no payments: the nearest one that has. */
    val nearest: Period?,
    /** No payment of the period has a category, but some have none. */
    val noneCategorised: Boolean,
)

/** Who was paid, on the page of a category. */
data class PaidRow(
    val name: String,
    val about: String,
    val amount: Figure,
    val filter: TransactionFilter,
)

data class CategoryModel(
    val name: String,
    val period: Period,
    val soFar: String?,
    val amount: Figure?,
    val changeWords: String,
    val usually: Figure?,
    val chart: Chart?,
    val smaller: List<CategoryRow>,
    val paid: List<PaidRow>,
    /** Every payment of the category in the period. */
    val every: TransactionFilter,
    val payments: Int,
)

/** One group of payments without a category, as its own page on a small screen. */
data class UncategorisedGroupRef(
    val group: String,
    val wentOut: Boolean,
    val allTime: Boolean,
) : PageRef
