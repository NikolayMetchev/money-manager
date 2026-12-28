package com.moneymanager.presenter.spending

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.setup.CategoryNode
import com.moneymanager.domain.model.setup.withAllIn
import com.moneymanager.presenter.core.leftOutByPerson
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.query.SpendingGaps
import com.moneymanager.query.SpendingLine
import com.moneymanager.query.SpendingPay
import com.moneymanager.query.SpendingPeriod

/** Which side of a period's payments is meant. */
internal enum class Side(
    val of: (SpendingLine) -> BigDecimal,
) {
    OUT({ it.wentOut }),
    IN({ it.cameIn }),
}

internal fun SpendingPeriod.of(asset: AssetKey): List<SpendingLine> = lines.filter { it.asset.key == asset }

internal fun SpendingPeriod.payOf(asset: AssetKey): List<SpendingPay> = pay.filter { it.asset.key == asset }

internal fun SpendingPeriod.cameIn(asset: AssetKey): BigDecimal = of(asset).total { it.cameIn } + payOf(asset).total { it.cameIn }

internal fun SpendingPeriod.wentOut(asset: AssetKey): BigDecimal = of(asset).total { it.wentOut }

/**
 * The currencies of these periods: the default first, then those with the most payments. A currency that has nothing in
 * them isn't there.
 */
internal fun currenciesOf(
    periods: List<SpendingPeriod>,
    defaultCurrency: String?,
): List<AssetName> {
    val lines = periods.flatMap { period -> period.lines.map { it.asset to it.payments } + period.pay.map { it.asset to it.payslips.size } }
    val payments = lines.groupBy({ it.first }, { it.second }).mapValues { [_, counts] -> counts.sum() }
    return payments.keys.sortedWith(
        compareByDescending<AssetName> { it.symbol == defaultCurrency }.thenByDescending { payments.getValue(it) }.thenBy { it.symbol },
    )
}

/** The categories as a tree, the largest first, with what has none among the top ones. */
internal class Tree(
    private val categories: List<CategoryNode>,
    private val now: List<SpendingLine>,
    private val before: List<SpendingLine>,
    private val asset: AssetName,
    private val side: Side,
) {
    private val children = categories.groupBy { it.parent }
    private val ids = categories.map { it.id }.toSet()

    private fun sum(
        lines: List<SpendingLine>,
        wanted: Set<Long?>,
    ): BigDecimal = lines.filter { it.category in wanted }.total(side.of)

    /** A category without payments on this side in either period isn't listed. */
    private fun has(wanted: Set<Long?>): Boolean =
        (now + before).any { it.category in wanted && (!side.of(it).isZero() || (side == Side.OUT && !it.refunded.isZero())) }

    private fun rows(
        nodes: List<CategoryNode>,
        largest: BigDecimal,
    ): List<CategoryRow> =
        nodes
            .mapNotNull { node ->
                val all = categories.withAllIn(node.id)
                if (!has(all)) return@mapNotNull null
                val smaller = rows(children[node.id].orEmpty(), largest)
                val notSaid =
                    if (smaller.isNotEmpty() && has(setOf(node.id))) {
                        listOf(row(CategoryRow.NOT_SAID, "${node.name}, not said which", setOf(node.id), largest))
                    } else {
                        emptyList()
                    }
                row(node.id, node.name, all, largest).copy(children = sorted(smaller + notSaid))
            }.let(::sorted)

    private fun sorted(rows: List<CategoryRow>): List<CategoryRow> =
        rows.sortedByDescending { values.getValue(it.copy(children = emptyList())) }

    private val values = mutableMapOf<CategoryRow, BigDecimal>()

    private fun row(
        category: Long?,
        name: String,
        wanted: Set<Long?>,
        largest: BigDecimal,
    ): CategoryRow {
        val value = sum(now, wanted)
        val previous = sum(before, wanted)
        val refunded = now.filter { it.category in wanted }.total { it.refunded }
        val note =
            when {
                side != Side.OUT -> ""
                value < ZERO -> "More came back than was spent"
                !refunded.isZero() -> "after ${asset.written(refunded, Signs.NONE).number} refunded"
                else -> ""
            }
        val row =
            CategoryRow(
                category,
                name,
                asset.written(value),
                asset.change(value, previous),
                fraction(value, largest),
                fraction(previous, largest),
                note,
            )
        values[row] = value
        return row
    }

    /** The largest that any bar of this tree reaches. */
    private fun largest(roots: List<CategoryNode>): BigDecimal {
        val wanted: List<Set<Long?>> = roots.map { categories.withAllIn(it.id) } + setOf(setOf(null))
        return largestOf(wanted.flatMap { listOf(sum(now, it), sum(before, it)) })
    }

    fun rows(): List<CategoryRow> {
        val roots = categories.filter { it.parent == null || it.parent !in ids }
        val largest = largest(roots)
        val none = if (has(setOf(null))) listOf(row(null, "No category", setOf(null), largest)) else emptyList()
        return sorted(rows(roots, largest) + none)
    }

    /** The smaller categories of [category], as on its page. */
    fun smallerOf(category: Long): List<CategoryRow> {
        val inside = children[category].orEmpty()
        val largest = largest(inside)
        val notSaid =
            if (inside.isNotEmpty() && has(setOf(category))) {
                listOf(row(CategoryRow.NOT_SAID, "Not said which", setOf(category), largest))
            } else {
                emptyList()
            }
        return sorted(rows(inside, largest) + notSaid)
    }
}

internal fun payRows(
    now: List<SpendingPay>,
    before: List<SpendingPay>,
): List<PayRowModel> {
    val several = (now + before).map { it.subject }.distinct().groupBy { it.substringBeforeLast(" #") }
    return now.sortedByDescending { it.cameIn }.map { pay ->
        val previous = before.filter { it.subject == pay.subject }.total { it.cameIn }
        val name = if (several[pay.employer].orEmpty().size > 1) pay.subject else pay.employer
        val gross =
            "Gross ${pay.asset.written(pay.gross, Signs.NONE).number}, " +
                "deductions ${pay.asset.written(pay.deductions, Signs.NONE).number}"
        val into =
            if (pay.into.size > 1) {
                val [first, amount] = pay.into.first()
                "${pay.asset.written(amount).number} into ${first.name}, " +
                    pay.into.drop(1).joinToString { [account, value] -> "and ${pay.asset.written(value).number} into ${account.name}" } +
                    ". "
            } else {
                ""
            }
        PayRowModel("Pay, $name", into + gross, pay.asset.written(pay.cameIn), pay.asset.change(pay.cameIn, previous), pay.payslips)
    }
}

internal fun missingRows(
    gaps: SpendingGaps,
    period: Period,
): List<MissingRow> {
    val accounts =
        gaps.accounts.map { gap ->
            val says = if (gap.endsEarly) "nothing after" else "nothing before"
            MissingRow("${gap.account.name} has $says ${dateText(gap.day)}", (gap.account.key as? AccountKey.Linked)?.id)
        }
    val uncounted =
        gaps.uncounted.takeIf { it > 0 }?.let { count ->
            val words = if (count == 1) "1 payment of ${period.title} isn't" else "$count payments of ${period.title} aren't"
            MissingRow("$words counted yet", null)
        }
    return accounts + listOfNotNull(uncounted)
}

internal fun leftOut(gaps: SpendingGaps): List<String> = leftOutByPerson(gaps.noOwner, gaps.others)

internal fun chartOf(
    columns: List<Period>,
    chosen: Period,
    asset: AssetName,
    series: List<String>,
    what: String,
    values: (Int) -> List<BigDecimal>,
): Chart {
    val all = columns.indices.map(values)
    val largest = largestOf(all.flatten())
    val last = columns.lastOrNull()
    val drawn =
        columns.mapIndexed { index, period ->
            Column(
                period,
                columnLabel(period),
                period.title,
                all[index].map { fraction(it, largest) },
                all[index].map { asset.written(it) },
                chosen = period.span == chosen.span || (chosen.kind == PeriodKind.DATES && period == last),
            )
        }
    val ofOne = all.map { it.last() }
    val high = ofOne.indices.maxByOrNull { ofOne[it] }
    val low = ofOne.indices.minByOrNull { ofOne[it] }
    val says =
        if (high == null || low == null) {
            what
        } else {
            "$what, ${columns.size} columns. Largest ${series.last()} ${columns[high].title}, ${asset.written(ofOne[high])}. " +
                "Smallest ${columns[low].title}, ${asset.written(ofOne[low])}"
        }
    return Chart(says, series, drawn)
}

internal fun AssetName.choice() = CurrencyChoice(key, symbol)
