package com.moneymanager.pages.checks

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.BalanceCheck
import com.moneymanager.core.engine.BalancePoint
import com.moneymanager.core.queries.CheckLeg
import com.moneymanager.pages.frame.BalanceCheckRef
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.parts.figure
import com.moneymanager.pages.transactions.PaymentForm

internal val BalanceCheck.title: String get() = "$account, $asset"

internal val BalanceCheck.ref: BalanceCheckRef get() = BalanceCheckRef(accountId, account, asset)

/** How far the newest statement is from our balance, beyond what there was before the first one. */
private val BalanceCheck.off: BigDecimal
    get() = points.last().difference - points.first().difference

/** One line of the list for each account and asset that has a balance, those that don't agree first. */
internal fun balanceLines(
    checks: List<BalanceCheck>,
    decimals: Map<String, Int>,
): CheckPart =
    CheckPart(
        checks
            .map { check ->
                val last = check.breaks.lastOrNull()
                val off = check.off
                val says =
                    when {
                        last == null -> ""
                        off.sameAs(BigDecimal.ZERO) -> "${counted(check.breaks.size, "break")} that cancel"
                        else -> "${figure(off.abs(), check.asset, decimals[check.asset] ?: 0, Signs.NONE).number} off"
                    }
                val about =
                    when (val first = check.breaks.firstOrNull()) {
                        null -> "Agrees until ${dayText(check.points.last().time)}"
                        else -> "Agrees until ${dayText(first.after.time)}"
                    }
                CheckLine(check.ref, check.title, about, says)
            }.sortedWith(compareBy({ it.agrees }, { it.title.lowercase() })),
    )

/** "We have 40.00 more than they say". */
private fun ours(
    difference: BigDecimal,
    amount: (BigDecimal) -> String,
): String = "we have ${amount(difference.abs())} ${if (difference < BigDecimal.ZERO) "more" else "less"} than they say"

private fun verdicts(
    check: BalanceCheck,
    unchecked: Int,
    firstDate: String?,
    amount: (BigDecimal) -> String,
): List<Verdicts> {
    val first = check.points.first()
    val last = check.points.last()
    val lines = mutableListOf<Verdicts>()
    val firstBreak = check.breaks.firstOrNull()
    if (firstBreak == null) {
        lines += Verdicts(Standing.AGREES, "It agrees with its statements until ${dayText(last.time)}.")
    } else {
        lines += Verdicts(Standing.AGREES, "It agrees with its statements until ${dayText(firstBreak.after.time)}.")
        val off = check.off
        val since =
            if (off.sameAs(BigDecimal.ZERO)) {
                "It agrees again since ${dayText(
                    check.breaks
                        .last()
                        .at.time,
                )}."
            } else {
                "Since ${dayText(firstBreak.at.time)} ${ours(off, amount)}."
            }
        lines += Verdicts(if (off.sameAs(BigDecimal.ZERO)) Standing.UNEXPLAINED else Standing.DIFFERS, since)
    }
    val opening = first.difference
    if (!opening.sameAs(BigDecimal.ZERO)) {
        val before = firstDate?.let { " before ${dayText(it)}, the first day that we know of" }.orEmpty()
        lines += Verdicts(Standing.UNEXPLAINED, "It held ${amount(opening)}$before.")
    }
    if (unchecked > 0) {
        lines += Verdicts(Standing.NOT_CHECKED, "${counted(unchecked, "payment")} since then can't be checked yet.")
    }
    return lines
}

/** What the page of a check is made from, besides the check. */
internal class BalanceRead(
    val legs: Map<Long, CheckLeg>,
    val findings: List<List<Finding>>,
    val adds: List<PaymentForm?>,
    val unchecked: Int,
    val firstDate: String?,
    val decimals: Int,
)

internal fun balancePage(
    check: BalanceCheck,
    read: BalanceRead,
): BalancePage {
    fun written(
        value: BigDecimal,
        signs: Signs,
    ): Figure = figure(value, check.asset, read.decimals, signs)

    val amount = { value: BigDecimal -> written(value, Signs.NONE).toString() }

    fun stated(point: BalancePoint) =
        StatedBalance(
            "Statement of ${dayText(point.time)}",
            written(point.stated, Signs.BALANCE),
            point.lines.firstOrNull(),
            point.stated.toString().takeIf { point.lines.size == 1 },
        )

    val opening = check.points.first().difference
    return BalancePage(
        check.title,
        check.accountId,
        verdicts(check, read.unchecked, read.firstDate, amount),
        check.breaks
            .mapIndexed { index, broken ->
                // What we think it held: ours, and what it held before we know of anything.
                var running = broken.after.ours + opening
                val rows =
                    broken.legs.mapNotNull(read.legs::get).map { leg ->
                        running += leg.amount
                        BreakRow(
                            leg.transaction,
                            leg.id,
                            shortDay(leg.date),
                            leg.description,
                            written(leg.amount, Signs.CHANGE),
                            written(running, Signs.BALANCE).number,
                        )
                    }
                BreakView(
                    "${amount(broken.change.abs())} ${if (broken.change < BigDecimal.ZERO) "more" else "less"}",
                    stated(broken.after),
                    stated(broken.at),
                    rows,
                    read.findings[index],
                    read.adds[index],
                )
            }.asReversed(),
        check.points
            .filter { it.difference.sameAs(opening) }
            .asReversed()
            .map(::stated),
    )
}
