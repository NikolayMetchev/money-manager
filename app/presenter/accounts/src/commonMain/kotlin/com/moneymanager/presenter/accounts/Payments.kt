package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.parts.monthText
import com.moneymanager.presenter.parts.shortDay
import com.moneymanager.query.LegLine
import com.moneymanager.query.PageAnchor
import com.moneymanager.query.TransactionFilter
import com.moneymanager.query.TransactionQueries
import com.moneymanager.query.TransactionRow
import kotlinx.datetime.LocalDate

/** A line of an account's list: a transaction, or what a statement said it held. */
sealed interface PaymentLine {
    val key: String
    val date: String
}

data class Payment(
    val transaction: Long,
    override val date: String,
    /** The day and month, as a row shows them. */
    val day: String,
    /** The month and year that the row is listed under. */
    val month: String,
    /** The other side. */
    val name: String,
    val about: String,
    /** What the account itself got or gave. */
    val amounts: List<Figure>,
    /** What it held after it. */
    val after: String,
    /** What was charged on each of [amounts], in their order, where it is known. */
    val amountFees: List<List<Figure>>,
    /** What else it was charged. */
    val fees: List<Figure>,
    /** It didn't happen: it is shown and never counted. */
    val struck: Boolean,
) : PaymentLine {
    override val key: String get() = "payment $transaction"
}

data class StatementSays(
    override val date: String,
    val asset: String,
    val says: String,
    val standing: Standing,
) : PaymentLine {
    override val key: String get() = "statement $date $asset"
}

data class Payments(
    val lines: List<PaymentLine>,
    /** There are older ones than these. */
    val more: Boolean,
    /** There are newer ones, when the list was opened at one transaction. */
    val newer: Boolean = false,
    /** A search stopped before it had its rows: the day it has looked back to. */
    val lookedTo: String? = null,
)

/** Which of an account's payments are listed. */
data class PaymentFilter(
    val asset: AssetKey? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    /** Words that the payment has in it. A search has no balance after each row. */
    val text: String = "",
    /** Those that didn't happen are left out. */
    val hideVoided: Boolean = false,
)

/**
 * Which part of the list is read: [older] parts more than the first towards the oldest, and, when it is opened at the
 * transaction [at], [newer] parts more towards the newest.
 */
data class PaymentWindow(
    val older: Int = 0,
    val newer: Int = 0,
    val at: Long? = null,
)

/** How many payments are read at a time. */
const val PAYMENTS_PART = 100

/** The payments of [account] in [window], with the newest statement balance and those that differ between them. */
internal suspend fun payments(
    queries: TransactionQueries,
    account: AccountKey,
    feeAccount: AccountKey?,
    checks: List<BalanceCheck>,
    filter: PaymentFilter,
    window: PaymentWindow,
): Payments {
    val wanted = TransactionFilter(account, filter.from, filter.to, filter.asset, text = filter.text.trim())
    val first =
        window.at?.let {
            // A transaction that the filter leaves out can't be opened at, so the list starts at the newest.
            runCatchingCancellable { queries.page(wanted, PAYMENTS_PART, PageAnchor.At(it)) }.getOrNull()
        } ?: queries.page(wanted, PAYMENTS_PART)
    val rows = first.rows.toMutableList()
    var older = first.older
    var newer = first.newer
    var lookedTo = first.lookedTo
    var parts = window.older
    // A narrowed list that stopped looking goes on only when it is asked to.
    while (older != null && parts > 0) {
        val page = queries.page(wanted, PAYMENTS_PART, PageAnchor.Older(older))
        rows += page.rows
        older = page.older
        lookedTo = page.lookedTo
        parts--
    }
    parts = window.newer
    while (newer != null && parts > 0) {
        val page = queries.page(wanted, PAYMENTS_PART, PageAnchor.Newer(newer))
        rows.addAll(0, page.rows)
        newer = page.newer
        parts--
    }
    val shown = if (filter.hideVoided) rows.filter { it.voidReason == null } else rows
    val assets = rows.flatMap { it.legs }.associate { it.asset.symbol to it.asset }
    val statements =
        checks
            // Statements between the rows of a search would say nothing about them.
            .takeIf { wanted.text.isEmpty() }
            .orEmpty()
            .flatMap { check ->
                val asset = assets[check.asset]
                val points = (check.breaks.map { it.at } + check.points.takeLast(1)).distinct()
                points.mapNotNull { point ->
                    if (asset == null || (filter.asset != null && asset.key != filter.asset)) return@mapNotNull null
                    val standing =
                        when {
                            check.breaks.isNotEmpty() -> Standing.DIFFERS
                            check.unreconciled != null -> Standing.UNEXPLAINED
                            else -> Standing.AGREES
                        }
                    val date = dayOf(point.time)
                    StatementSays(
                        date.toString(),
                        check.asset,
                        "A statement of ${dateText(date)} says it held ${written(point.stated, asset, Signs.BALANCE)}",
                        standing,
                    )
                }
            }.distinctBy { it.key }
    val oldest = rows.lastOrNull()?.date
    val newest = rows.firstOrNull()?.date
    val between =
        statements.filter { statement ->
            oldest != null && (older == null || statement.date >= oldest) &&
                (newer == null || statement.date <= newest.orEmpty()) &&
                (filter.to == null || statement.date <= filter.to.toString())
        }
    val lines: List<PaymentLine> = shown.map { payment(it, account, feeAccount) } + between
    // A statement says what was held once its day was over, so it stands above the payments of its day.
    return Payments(
        lines.sortedWith(compareByDescending<PaymentLine> { it.date }.thenBy { it is Payment }),
        older != null,
        newer != null,
        lookedTo?.let(::dayText),
    )
}

private fun payment(
    row: TransactionRow,
    account: AccountKey,
    feeAccount: AccountKey?,
): Payment {
    val mine = row.legs.filter { it.account.key == account }
    val others = row.legs.filter { it.account.key != account }
    val fee = feeAccount?.let { key -> others.filter { it.account.key == key } }.orEmpty()
    val names =
        others
            .filter { it.account.key != feeAccount }
            .map { listOf(it.account.name, it.account.told).filter(String::isNotEmpty).joinToString(" ") }
            .distinct()
    val totals = linkedMapOf<AssetKey, Pair<AssetName, BigDecimal>>()
    val after = mutableMapOf<AssetKey, BigDecimal>()
    for (leg in mine) {
        totals[leg.asset.key] = leg.asset to ((totals[leg.asset.key]?.second ?: BigDecimal.ZERO) + leg.amount)
        leg.balanceAfter?.let { after[leg.asset.key] = it }
    }
    val assetOf = mine.associate { it.id to it.asset.key }
    val chargedAsset = fee.mapNotNull { charge -> assetOf[charge.chargedOn]?.let { charge.id to it } }.toMap()
    val name =
        when {
            names.size > 1 -> "${names.size} accounts"
            names.size == 1 -> names.single()
            else -> row.description.ifEmpty { "Exchange" }
        }
    return Payment(
        row.id,
        row.date,
        shortDay(row.date),
        monthText(row.date),
        name,
        row.voidReason?.let { "Didn't happen: $it" } ?: row.description.takeIf { it != name }.orEmpty(),
        totals.values.map { [asset, value] -> written(value, asset, Signs.CHANGE) },
        totals.entries
            .singleOrNull()
            ?.let { [key, held] -> after[key]?.let { written(it, held.first).number } }
            .orEmpty(),
        totals.keys.map { key -> fee.filter { chargedAsset[it.id] == key }.map { it.charge() } },
        fee.filter { it.id !in chargedAsset }.map { it.charge() },
        row.voidReason != null,
    )
}

private fun LegLine.charge(): Figure = written(amount.abs(), asset, Signs.NONE)
