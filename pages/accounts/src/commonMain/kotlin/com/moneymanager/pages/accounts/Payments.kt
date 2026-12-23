package com.moneymanager.pages.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.BalanceCheck
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.AssetName
import com.moneymanager.core.queries.MAX_PAGE_ROWS
import com.moneymanager.core.queries.PageAnchor
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.core.queries.TransactionRow
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.parts.dateText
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
    /** A fee. */
    val note: String,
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
)

/** Which of an account's payments are listed. */
data class PaymentFilter(
    val asset: AssetKey? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
)

/** The newest [count] payments of [account], with the newest statement balance and those that differ between them. */
internal suspend fun payments(
    queries: TransactionQueries,
    account: AccountKey,
    feeAccount: AccountKey?,
    checks: List<BalanceCheck>,
    filter: PaymentFilter,
    count: Int,
): Payments {
    val rows = mutableListOf<TransactionRow>()
    var anchor: PageAnchor = PageAnchor.Newest
    var more = false
    val wanted = TransactionFilter(account, filter.from, filter.to, filter.asset)
    do {
        val page = queries.page(wanted, minOf(count - rows.size, MAX_PAGE_ROWS), anchor)
        rows += page.rows
        val older = page.older
        more = older != null
        if (older != null) anchor = PageAnchor.Older(older)
    } while (more && rows.size < count)
    val assets = rows.flatMap { it.legs }.associate { it.asset.symbol to it.asset }
    val statements =
        checks
            .flatMap { check ->
                val asset = assets[check.asset]
                val shown = (check.breaks.map { it.at } + check.points.takeLast(1)).distinct()
                shown.mapNotNull { point ->
                    if (asset == null || (filter.asset != null && asset.key != filter.asset)) return@mapNotNull null
                    val agrees = check.breaks.isEmpty()
                    val date = dayOf(point.time)
                    StatementSays(
                        date.toString(),
                        check.asset,
                        "A statement of ${dateText(date)} says it held ${written(point.stated, asset, Signs.BALANCE)}",
                        if (agrees) Standing.AGREES else Standing.DIFFERS,
                    )
                }
            }.distinctBy { it.key }
    val oldest = rows.lastOrNull()?.date
    val lines: List<PaymentLine> =
        rows.map { payment(it, account, feeAccount) } +
            statements.filter { oldest != null && (!more || it.date >= oldest) && (filter.to == null || it.date <= filter.to.toString()) }
    // A statement says what was held once its day was over, so it stands above the payments of its day.
    return Payments(lines.sortedWith(compareByDescending<PaymentLine> { it.date }.thenBy { it is Payment }), more)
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
    val name =
        when {
            names.size > 1 -> "${names.size} accounts"
            names.size == 1 -> names.single()
            else -> row.description.ifEmpty { "Exchange" }
        }
    return Payment(
        row.id,
        row.date,
        dayOfMonth(row.date),
        monthText(row.date),
        name,
        row.voidReason?.let { "Didn't happen: $it" } ?: row.description.takeIf { it != name }.orEmpty(),
        totals.values.map { [asset, value] -> written(value, asset, Signs.CHANGE) },
        totals.entries
            .singleOrNull()
            ?.let { [key, held] -> after[key]?.let { written(it, held.first).number } }
            .orEmpty(),
        fee.joinToString { "Fee ${written(it.amount.abs(), it.asset, Signs.NONE)}" },
        row.voidReason != null,
    )
}
