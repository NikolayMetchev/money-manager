package com.moneymanager.pages.pay

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.queries.NetPay
import com.moneymanager.core.queries.PayLine
import com.moneymanager.core.queries.PayLineKind
import com.moneymanager.core.queries.PayProblem
import com.moneymanager.core.queries.PayslipDetail
import com.moneymanager.core.queries.PossiblePayment
import com.moneymanager.core.queries.periodName
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.parts.dateText

/** A line of a payslip as it is listed. [leg] and [line] lead to where it was read. */
data class PayLineRow(
    val name: String,
    /** "not pay", "refund", or "To Harbour Pension". */
    val note: String,
    val account: String,
    val amount: Figure,
    val leg: Long?,
    val line: Long,
)

data class SoFarRow(
    val figure: String,
    val before: String,
    val adds: String,
    val expected: String,
    val printed: String,
    val agrees: Boolean,
)

/** A payment that could be the net pay. */
data class PaymentChoice(
    val says: String,
    val amount: Figure,
    val record: Long,
    val right: Boolean,
)

/** What a payslip's verdict says, and what can be done about it. */
enum class PayFix {
    NONE,
    FILL_MISSING,
    CORRECT,
    NOT_NET_PAY,
}

data class PayVerdict(
    val standing: Standing,
    val says: String,
    val fix: PayFix = PayFix.NONE,
)

/** A share of where the pay went. [size] is its amount, which is what it is drawn by. */
data class PayShare(
    val name: String,
    val amount: Figure,
    val size: BigDecimal,
)

data class PayslipPage(
    val title: String,
    val facts: List<String>,
    val gross: Figure?,
    val deducted: Figure?,
    val net: Figure?,
    val verdicts: List<PayVerdict>,
    val earnings: List<PayLineRow>,
    val deductions: List<PayLineRow>,
    val onTop: List<PayLineRow>,
    val onTopTotal: Figure?,
    val soFar: List<SoFarRow>,
    val soFarSays: String,
    /** "Into Everyday account, 28 February", or empty. */
    val received: String,
    val possible: List<PaymentChoice>,
    /** The record of the payslip itself, and the bank's once it has arrived. */
    val record: Long,
    val bankRecord: Long?,
    val transaction: Long,
    val source: String,
    val typed: Boolean,
    /** A PDF whose page can be typed again. */
    val correctable: Boolean,
    /** A person typed the whole of it, and can change what was typed. */
    val changeable: Boolean,
    val missingBefore: MissingPayRef?,
    /** Where the pay went, the net first; empty if it can't be told, and [sharesSay] then says why. */
    val shares: List<PayShare>,
    val sharesSay: String,
)

internal fun payslipPage(
    detail: PayslipDetail,
    possible: List<PossiblePayment>,
    correctable: Boolean,
    changeable: Boolean,
): PayslipPage {
    val summary = detail.summary
    val asset = summary.asset
    val netPay = summary.netPay

    fun row(line: PayLine): PayLineRow {
        val note =
            when (line.kind) {
                PayLineKind.NOT_PAY -> "not pay"
                PayLineKind.REFUND -> "refund"
                PayLineKind.GIVEN_UP -> "To ${line.account.name}"
                else -> ""
            }
        val name = line.description.ifEmpty { line.figure.orEmpty() }
        return PayLineRow(name, note, line.account.name, money(line.amount, asset), line.leg, line.line)
    }

    val received = (netPay as? NetPay.Arrived)?.let { "Into ${it.account.name}, ${dateText(it.date)}" }.orEmpty()
    val verdicts = mutableListOf<PayVerdict>()
    for (problem in detail.problems) {
        val says =
            when (problem) {
                PayProblem.NotAtBank -> "The net pay hasn't arrived at the bank"
                is PayProblem.BankDiffers -> "The bank received ${problemWords(problem).substringBefore(" at the bank")}"
                is PayProblem.TotalsDiffer -> "The totals so far stop adding up here: ${problem.figure}"
                is PayProblem.NoTotals -> "No total so far is given for ${problem.figure}"
                PayProblem.Twice -> "Another payslip is for the same period, with the same net pay"
                else -> problemWords(problem)
            }
        val fix = if (problem is PayProblem.TotalsDiffer && correctable) PayFix.CORRECT else PayFix.NONE
        verdicts += PayVerdict(Standing.DIFFERS, says, fix)
    }
    if (netPay is NetPay.Arrived) {
        verdicts +=
            PayVerdict(
                Standing.AGREES,
                "It adds up, and ${netPay.account.name} received it on ${dateText(netPay.date, withYear = false)}",
                PayFix.NOT_NET_PAY,
            )
    }
    detail.missingBefore?.let {
        verdicts +=
            PayVerdict(
                Standing.UNEXPLAINED,
                "${periodName(it).replaceFirstChar { first -> first.uppercase() }} is missing, just before this one",
                PayFix.FILL_MISSING,
            )
    }
    val onTop = detail.lines.filter { it.kind == PayLineKind.ON_TOP }
    val earnings =
        detail.lines.filter {
            it.kind == PayLineKind.EARNING ||
                it.kind == PayLineKind.GIVEN_UP ||
                it.kind == PayLineKind.REFUND ||
                it.kind == PayLineKind.NOT_PAY
        }
    val unexplained = detail.soFar.firstOrNull { !it.agrees }
    val [shares, sharesSay] = sharesOf(detail)
    return PayslipPage(
        detail.employer,
        listOfNotNull(
            detail.employee.takeIf { it.isNotEmpty() }?.let { "Employee $it" },
            "paid ${dateText(summary.date)}",
            summary.period.ifEmpty { null },
            detail.taxCode?.let { "tax code $it" },
        ),
        summary.gross?.let { money(it, asset) },
        summary.gross?.let { money(detail.deductions, asset) },
        summary.net?.let { money(it, asset) },
        verdicts,
        earnings.map(::row),
        detail.lines.filter { it.kind == PayLineKind.DEDUCTION }.map(::row),
        onTop.map(::row),
        onTop.takeIf { it.isNotEmpty() }?.let { lines -> money(lines.fold(BigDecimal.ZERO) { sum, line -> sum + line.amount }, asset) },
        detail.soFar.map { total ->
            SoFarRow(
                total.figure,
                number(total.before, asset),
                number(total.adds, asset),
                number(total.expected, asset),
                total.printed?.let { number(it, asset) }.orEmpty(),
                total.agrees,
            )
        },
        when {
            detail.soFar.none { it.printed != null } -> "No totals so far are printed"
            unexplained == null -> "The totals so far agree"
            unexplained.missing != null -> "The missing ${periodName(checkNotNull(unexplained.missing))} explains the difference"
            else -> "The totals so far don't agree"
        },
        received,
        if (netPay is NetPay.Arrived) {
            emptyList()
        } else {
            possible.map {
                PaymentChoice(
                    "${dateText(it.date, withYear = false)}, into ${it.account.name}",
                    it.amount.figure(),
                    it.record,
                    it.right,
                )
            }
        },
        summary.record,
        (netPay as? NetPay.Arrived)?.record,
        summary.transaction,
        detail.source.name,
        detail.source.typed,
        correctable,
        changeable,
        detail.missingBefore?.let { MissingPayRef(detail.subject, it.payDay) },
        shares,
        sharesSay,
    )
}

/** Where the gross pay went. Only what adds up is shown. */
private fun sharesOf(detail: PayslipDetail): Pair<List<PayShare>, String> {
    val summary = detail.summary
    val gross = summary.gross
    val net = summary.net
    if (gross == null || net == null) {
        val missing = if (gross == null) "gross" else "net"
        return emptyList<PayShare>() to "It gives no $missing pay, so there is nothing to show of where it went"
    }

    fun total(vararg kinds: PayLineKind) = detail.lines.filter { it.kind in kinds }.fold(BigDecimal.ZERO) { sum, line -> sum + line.amount }
    val extra = total(PayLineKind.REFUND, PayLineKind.NOT_PAY)
    val deductions =
        detail.lines
            .filter { it.kind == PayLineKind.DEDUCTION }
            .groupBy { SHORT_NAMES[it.figure] ?: it.figure ?: it.description }
            .map { [name, lines] -> name to lines.fold(BigDecimal.ZERO) { sum, line -> sum + line.amount } }
    val parts = listOf("Net" to net) + deductions
    // A share of nothing, or less, can't be drawn, and shares that don't add up to the pay would mislead.
    val adds = parts.fold(BigDecimal.ZERO) { sum, part -> sum + part.second }.compareTo(gross + extra) == 0
    if (!adds || parts.any { it.second <= BigDecimal.ZERO }) {
        return emptyList<PayShare>() to "Its lines don't add up to the net pay, so there is nothing to show of where it went"
    }
    val says = if (extra > BigDecimal.ZERO) "Of the gross pay and what was paid with it" else ""
    return parts.map { [name, size] -> PayShare(name, money(size, summary.asset), size) } to says
}

private val SHORT_NAMES = mapOf("Income tax" to "Tax", "National Insurance" to "NI")
