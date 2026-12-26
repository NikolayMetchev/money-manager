package com.moneymanager.pages.transactions

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.LegLine
import com.moneymanager.core.queries.NotCounted
import com.moneymanager.core.queries.TransactionRow
import com.moneymanager.core.queries.TransactionTotals
import com.moneymanager.core.queries.UNRESOLVED_ASSET
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure
import kotlinx.datetime.LocalDate

/** One payment as the list shows it. */
data class RowModel(
    val id: Long,
    /** The heading that it is listed under. */
    val date: String,
    /** The accounts that the money went between. */
    val name: String,
    val note: String,
    val amounts: List<Figure>,
    /** It didn't happen. */
    val struck: Boolean,
    /** It isn't counted yet, so it has no transaction: [id] is then the oldest record of its event. */
    val waiting: Boolean = false,
) {
    /** Tells it from every other row of a list. */
    val key: Long get() = if (waiting) -id else id
}

/** How [row] is listed. With [account] chosen, only the other side is named. */
internal fun rowModel(
    row: TransactionRow,
    account: AccountKey? = null,
): RowModel {
    val gave = row.legs.filter { it.amount < BigDecimal.ZERO }.names(account)
    val received = row.legs.filter { it.amount > BigDecimal.ZERO }.names(account)
    val ends = listOf(side(gave), side(received)).filter { it.isNotEmpty() }
    val name = ends.joinToString(" → ").ifEmpty { row.description }
    val exchange = if (row.exchange) exchangeSentence(row.changes.map { figure(it.value, it.asset.symbol) }) else ""
    val notes =
        listOfNotNull(
            exchange.ifEmpty { null },
            row.voidReason?.let { "Didn't happen" },
            "Refund".takeIf { row.refund },
            row.category?.name,
            row.description.ifBlank { null }?.takeIf { it != name },
        )
    return RowModel(
        row.id,
        day(row.date),
        name,
        notes.joinToString(" · "),
        amounts(row),
        row.voidReason != null,
    )
}

/** An event that isn't counted: what it is, and in place of an amount what is in the way. */
internal fun rowModel(event: NotCounted): RowModel {
    val name = event.description.ifBlank { event.accounts.joinToString(" → ") }
    return RowModel(event.record, day(event.date), name, inTheWay(event), emptyList(), struck = false, waiting = true)
}

/** "Santander says 650.00 GBP, Card says 640.00 GBP" */
private fun inTheWay(event: NotCounted): String {
    if (event.reason == UNRESOLVED_ASSET) {
        val code = event.amounts.firstOrNull()?.asset
        return if (code == null) "Which asset is it?" else "Which asset is $code?"
    }
    val differ =
        event.amounts
            .map { it.amount.abs().toString() to it.asset }
            .distinct()
            .size > 1
    if (!differ) return event.reason
    return event.amounts
        .map { "${it.source} says ${figure(it.amount.abs(), it.asset, signs = Signs.NONE)}" }
        .distinct()
        .joinToString(", ")
}

private fun amounts(row: TransactionRow): List<Figure> {
    // An exchange says what was given for what, so neither has a sign.
    if (row.exchange) return row.changes.sortedBy { it.value }.map { figure(it.value, it.asset.symbol, signs = Signs.NONE) }
    if (row.changes.isNotEmpty()) return row.changes.map { figure(it.value, it.asset.symbol) }
    // It only moved between our own accounts, or between others'.
    return row.legs
        .filter { it.amount > BigDecimal.ZERO }
        .groupBy { it.asset }
        .map { [asset, legs] ->
            figure(legs.fold(BigDecimal.ZERO) { total, leg -> total + leg.amount }, asset.symbol, signs = Signs.NONE)
        }
}

private fun exchangeSentence(changes: List<Figure>): String {
    val gave = changes.filterNot { it.comesIn }.joinToString(" and ") { "${it.number.drop(1)} ${it.asset}" }
    val got = changes.filter { it.comesIn }.joinToString(" and ") { "${it.number.drop(1)} ${it.asset}" }
    return "Gave $gave for $got"
}

private fun List<LegLine>.names(account: AccountKey?): List<String> =
    filter { it.account.key != account }.map { it.account.name }.distinct()

private fun side(names: List<String>): String = if (names.size <= 1) names.firstOrNull().orEmpty() else "${names.size} accounts"

private const val ISO_DATE_LENGTH = 10

internal fun day(text: String): String = runCatching { dateText(LocalDate.parse(text.take(ISO_DATE_LENGTH))) }.getOrDefault(text)

/** "1,204" */
fun counted(number: Int): String = figure(BigDecimal(number.toString()), "", signs = Signs.NONE).number

/** "7 transactions", then what went out and what came in, and how many are [waiting] to be counted. */
fun totalsSentence(
    totals: TransactionTotals,
    waiting: Int = 0,
): String {
    val count = "${counted(totals.count)} ${if (totals.count == 1) "transaction" else "transactions"}"
    val notYet = "${counted(waiting)} not counted yet"
    // A list of only what isn't counted has no transactions to speak of.
    if (totals.count == 0 && waiting > 0) return notYet

    fun sum(
        label: String,
        amounts: List<String>,
    ) = amounts.takeIf { it.isNotEmpty() }?.let { "$label ${it.joinToString(", ")}" }
    return listOfNotNull(
        count,
        sum(
            "Went out",
            totals.totals
                .filter { it.wentOut.compareTo(BigDecimal.ZERO) != 0 }
                // Less than nothing went out where more was refunded than spent.
                .map { figure(it.wentOut, it.asset.symbol, signs = Signs.BALANCE).toString() },
        ),
        sum(
            "Came in",
            totals.totals
                .filter { it.cameIn.compareTo(BigDecimal.ZERO) != 0 }
                .map { figure(it.cameIn, it.asset.symbol, signs = Signs.NONE).toString() },
        ),
        notYet.takeIf { waiting > 0 },
    ).joinToString("   ")
}
