package com.moneymanager.query

import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.accountKey
import com.moneymanager.importer.MissingPayslip
import com.moneymanager.importer.TotalCheck
import com.moneymanager.importer.UnexplainedPay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.math.abs

// The list of All pay, with what is wrong and where it is put right (ui/pay.md, "All pay").

/** How far from a pay day a payment is still taken for it. */
private const val NEAR_DAYS = 3

/** The nearest day first. */
private val NEAR_OFFSETS = (-NEAR_DAYS..NEAR_DAYS).sortedBy { abs(it) }

/** The days a payment may be taken for the pay of [day]. */
internal fun nearPayDay(day: LocalDate): ClosedRange<LocalDate> =
    day.plus(-NEAR_DAYS, DateTimeUnit.DAY)..day.plus(NEAR_DAYS, DateTimeUnit.DAY)

private const val MONTHS_BEFORE_A_DOCUMENT_IS_DUE = 2

/** What the problems of the jobs are worked out from. */
internal class PayChecks(
    val missing: List<MissingPayslip>,
    val unexplained: List<UnexplainedPay>,
    val totals: List<TotalCheck>,
)

internal fun PayData.jobs(
    checks: PayChecks,
    today: LocalDate,
): List<PayJob> {
    val subjects = (payslips.map { it.subject } + documents.map { it.subject }).distinct()
    return subjects
        .map { job(it, checks, today) }
        .sortedWith(compareByDescending<PayJob> { it.paidLast }.thenBy { it.subject })
}

internal fun PayData.job(
    subject: String,
    checks: PayChecks,
    today: LocalDate,
): PayJob {
    val own = payslips.filter { it.subject == subject }
    val [employer, employee] = jobParts(subject)
    val rows = payslipRows(subject, checks)
    val day = yearStartDay(subject)
    val starts =
        (
            own.map { yearStartOf(it) } +
                documents.filter { it.subject == subject }.map { it.yearStart } +
                rows.map { it.second }
        ).distinct()
            .sortedDescending()
    val named = documents.filter { it.subject == subject }.map { it.name }.firstOrNull()
    val years =
        starts.map { start ->
            val end = yearEnd(start)
            val slips = payslipsOf(subject, start)
            val document = documentOf(subject, start)
            val documentRow =
                if (document != null) {
                    val wrong = if (slips.isEmpty()) emptyList() else yearFigures(slips, document).filterNot { it.agrees }.map { it.figure }
                    PayRow.Document(
                        document.name,
                        document.record,
                        document.date,
                        if (wrong.isEmpty()) emptyList() else listOf(PayProblem.TaxDiffers(wrong)),
                    )
                } else {
                    named
                        ?.takeIf { slips.isNotEmpty() && today >= end.plus(DatePeriod(months = MONTHS_BEFORE_A_DOCUMENT_IS_DUE)) }
                        ?.let { PayRow.Document(it, null, end, listOf(PayProblem.NoDocument(it))) }
                }
            val inYear = rows.filter { it.second == start }.map { it.first }.sortedByDescending { it.date }
            PayYearSummary(start, today <= end, listOfNotNull(documentRow) + inYear)
        }
    val owners =
        own
            .mapNotNull { (it.netPay as? NetPay.Arrived)?.account?.key as? AccountKey.Linked }
            .flatMap { owners[it.id].orEmpty() }
            .toSet()
    // Only for a job with no year of its own does the day matter.
    return PayJob(subject, employer, employee, owners, years.ifEmpty { listOf(PayYearSummary(yearOf(today, day), true, emptyList())) })
}

/** The payslips of a job, those that are missing and the payments that none explains, each with its year. */
private fun PayData.payslipRows(
    subject: String,
    checks: PayChecks,
): List<Pair<PayRow, LocalDate>> {
    val own = payslips.filter { it.subject == subject }
    // By day, as there can be thousands of both.
    val unexplained =
        checks.unexplained
            .filter { it.subject == subject }
            .groupByTo(mutableMapOf()) { it.date }

    fun take(
        day: LocalDate,
        fits: (UnexplainedPay) -> Boolean = { true },
    ): UnexplainedPay? {
        val open =
            NEAR_OFFSETS
                .asSequence()
                .mapNotNull { unexplained[day.plus(it, DateTimeUnit.DAY)] }
                .firstOrNull { payments -> payments.any(fits) }
        return open?.let { payments -> payments.first(fits).also(payments::remove) }
    }

    val missing =
        checks.missing.filter { it.subject == subject }.map { hole ->
            val row =
                PayRow.Missing(hole, periodName(hole), take(hole.payDay)?.let { paid(it) }, listOf(PayProblem.Missing))
            row to hole.yearStart
        }
    val printed = printedFigures(own)
    // A payment is that of the payslip nearest its day, so every payslip looks on its own day before any looks further.
    val differing = paidDifferently(own, unexplained)
    val here =
        own.map { payslip ->
            val problems = problemsOf(payslip, own, printed, checks, differing[payslip.record])
            PayRow.Payslip(payslip.summary(), problems) to yearStartOf(payslip)
        }
    val day = yearStartDay(subject)
    val alone =
        unexplained.values.flatten().map {
            val amount = Amount(assetName(it.asset), it.amount)
            PayRow.Unexplained(paid(it), listOf(PayProblem.PaidNoPayslip(amount))) to yearOf(it.date, day)
        }
    return here + missing + alone
}

/**
 * The payment that each payslip whose net pay hasn't arrived is of another amount. A payment is that of the payslip
 * nearest its day, so every payslip looks on its own day before any looks further.
 */
private fun paidDifferently(
    payslips: List<Payslip>,
    unexplained: Map<LocalDate, MutableList<UnexplainedPay>>,
): Map<Long, UnexplainedPay> {
    val found = mutableMapOf<Long, UnexplainedPay>()
    val waiting = payslips.filter { it.netPay == NetPay.NotArrived && it.net != null }
    for (offset in NEAR_OFFSETS) {
        for (payslip in waiting.filter { it.record !in found }) {
            val payments = unexplained[payslip.date.plus(offset, DateTimeUnit.DAY)].orEmpty()
            val other = payments.firstOrNull { it.asset == payslip.asset.symbol && it.amount.compareTo(checkNotNull(payslip.net)) != 0 }
            if (other != null) {
                unexplained.getValue(other.date).remove(other)
                found[payslip.record] = other
            }
        }
    }
    return found
}

private fun PayData.problemsOf(
    payslip: Payslip,
    job: List<Payslip>,
    printed: Set<String>,
    checks: PayChecks,
    other: UnexplainedPay?,
): List<PayProblem> {
    val problems = mutableListOf<PayProblem>()
    val net = payslip.net
    if (net != null && payslip.netPay == NetPay.NotArrived) {
        problems +=
            if (other == null) {
                PayProblem.NotAtBank
            } else {
                PayProblem.BankDiffers(Amount(payslip.asset, other.amount - net))
            }
    }
    checks.totals
        .of(payslip.subject)
        .firstOrNull { check -> check.problems.any { it.record == payslip.record && !it.document } }
        ?.let { problems += PayProblem.TotalsDiffer(it.figure) }
    missingTotal(payslip, job, printed)?.let { problems += PayProblem.NoTotals(it) }
    val twice =
        payslip.firstDate != null &&
            job.any {
                it !== payslip && it.firstDate == payslip.firstDate && it.net != null && payslip.net?.compareTo(it.net) == 0
            }
    if (twice) problems += PayProblem.Twice
    return problems
}

/** The figures that the payslips of a job print a total so far of. */
internal fun printedFigures(job: List<Payslip>): Set<String> =
    job.flatMap { slip -> slip.totals.filter { !it.own }.map { it.figure } }.toSet()

/**
 * A total so far that other payslips of the job print and this one lacks, for a figure that it, or one before it in its
 * year, has an amount of.
 */
internal fun PayData.missingTotal(
    payslip: Payslip,
    job: List<Payslip>,
    printed: Set<String>,
): String? {
    if (printed.isEmpty()) return null
    val start = yearStartOf(payslip)
    val soFar = job.filter { yearStartOf(it) == start && it.date <= payslip.date }
    return PayFigures.ORDER
        .plus(printed.sorted())
        .distinct()
        .firstOrNull { figure ->
            figure in printed &&
                payslip.printed(figure) == null &&
                soFar.any { slip -> slip.lines.any { figure in it.figures } }
        }
}

private fun PayData.assetName(symbol: String): AssetName =
    symbols.entries.firstOrNull { it.value == symbol }?.let { AssetName(AssetKey.Linked(it.key), symbol) }
        ?: AssetName(AssetKey.Named(symbol), symbol)

internal fun PayData.paid(payment: UnexplainedPay): PaidWithout {
    val id = payment.accountId
    return PaidWithout(
        payment.transaction,
        payment.date,
        AccountName(accountKey(id, payment.account), id?.let(names::get) ?: payment.account),
        Amount(assetName(payment.asset), payment.amount),
    )
}
