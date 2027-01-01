package com.moneymanager.presenter.checks

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.importengineapi.BalanceBreak
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.importengineapi.BalancePoint
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.parts.figure
import com.moneymanager.presenter.parts.shortDay
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.query.CheckLeg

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
                        last == null -> {
                            check.unreconciled
                                ?.let { "${figure(it.abs(), check.asset, decimals[check.asset] ?: 0, Signs.NONE).number} unreconciled" }
                                .orEmpty()
                        }

                        off.sameAs(BigDecimal.ZERO) -> {
                            "${counted(check.breaks.size, "break")} that cancel"
                        }

                        else -> {
                            "${figure(off.abs(), check.asset, decimals[check.asset] ?: 0, Signs.NONE).number} off"
                        }
                    }
                val about =
                    when (val first = check.breaks.firstOrNull()) {
                        null -> {
                            if (check.agrees) {
                                "Agrees until ${dayText(check.points.last().time)}"
                            } else {
                                "Statement of ${dayText(check.points.last().time)}"
                            }
                        }

                        else -> {
                            if (check.unreconciled == null) {
                                "Agrees until ${dayText(first.after.time)}"
                            } else {
                                "Changes after ${dayText(first.after.time)}"
                            }
                        }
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
    val last = check.points.last()
    val lines = mutableListOf<Verdicts>()
    val firstBreak = check.breaks.firstOrNull()
    val open = check.unreconciled
    if (open != null) {
        val before = firstDate?.let { " before ${dayText(it)}, the first day that we know of" }.orEmpty()
        val held = if (open < BigDecimal.ZERO) "owed" else "held"
        lines += Verdicts(Standing.UNEXPLAINED, "${amount(open.abs())} is unreconciled, unless it $held that$before.")
    }
    if (firstBreak == null) {
        if (open == null) lines += Verdicts(Standing.AGREES, "It agrees with its statements until ${dayText(last.time)}.")
    } else {
        if (open == null) {
            lines += Verdicts(Standing.AGREES, "It agrees with its statements until ${dayText(firstBreak.after.time)}.")
        }
        val off = check.off
        val since =
            if (off.sameAs(BigDecimal.ZERO)) {
                val again = if (open == null) "It agrees again" else "The difference is back to that"
                "$again since ${dayText(
                    check.breaks
                        .last()
                        .at.time,
                )}."
            } else {
                val besides = if (open == null) "" else " besides"
                "Since ${dayText(firstBreak.at.time)} ${ours(off, amount)}$besides."
            }
        lines += Verdicts(if (off.sameAs(BigDecimal.ZERO)) Standing.UNEXPLAINED else Standing.DIFFERS, since)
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
    val shown: BalanceShown,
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
            point.lines.firstOrNull() ?: point.listedBy,
            point.stated.toString().takeIf { point.lines.size == 1 },
        )

    val opening = check.points.first().difference
    val agreeing =
        check.points
            .filter { it.difference.sameAs(opening) }
            .asReversed()
    return BalancePage(
        check.title,
        check.accountId,
        verdicts(check, read.unchecked, read.firstDate, amount),
        check.breaks
            .mapIndexed { index, broken ->
                // What we think it held: ours, and what it held before we know of anything.
                val before = broken.after.ours + opening
                // Every amount is added up, and only those shown are written out.
                val legs = broken.legs.mapNotNull(read.legs::get)
                val after = legs.runningFold(before) { sum, leg -> sum + leg.amount }.drop(1)
                val parts = shownParts(legs.size, read.shown.between[broken.key] ?: 0)

                fun rows(range: IntRange) =
                    range.map { row ->
                        val leg = legs[row]
                        BreakRow(
                            leg.transaction,
                            leg.id,
                            shortDay(leg.date),
                            leg.description,
                            written(leg.amount, Signs.CHANGE),
                            written(after[row], Signs.BALANCE).number,
                        )
                    }
                BreakView(
                    "${amount(broken.change.abs())} ${if (broken.change < BigDecimal.ZERO) "more" else "less"}",
                    broken.key,
                    stated(broken.after),
                    stated(broken.at),
                    rows(parts.first),
                    parts.second.first - parts.first.last - 1,
                    rows(parts.second),
                    read.findings[index],
                    read.adds[index],
                )
            }.asReversed(),
        agreeing.take(read.shown.agreeing).map(::stated),
        agreeing.size,
        check.unreconciled != null,
    )
}

internal val BalanceBreak.key: Long get() = at.time.toEpochMilliseconds()

/** Which of [size] rows are shown at the start and which at the end, with [more] of those between asked for. */
internal fun shownParts(
    size: Int,
    more: Int,
): Pair<IntRange, IntRange> {
    val head = AT_EACH_END + more
    if (size <= head + AT_EACH_END) return (0 until size) to (size until size)
    return (0 until head) to (size - AT_EACH_END until size)
}
