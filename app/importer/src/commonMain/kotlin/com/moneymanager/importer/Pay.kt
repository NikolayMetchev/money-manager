package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.sql.read.decisions.PayLegs
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.observationmatcher.UNIDENTIFIED
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs

// Nothing about pay is stored but the pay periods that payslips state (attributes.md, "Pay periods"). What is missing or
// unexplained is worked out from them.

/** A payslip that a job should have, from the hole that it left. [after] is the record of the payslip before it. */
data class MissingPayslip(
    val subject: String,
    val after: Long,
    val firstDate: LocalDate,
    val lastDate: LocalDate,
    val yearStart: LocalDate,
    /** When it would have been paid: as far after the pay day before it as the periods are apart. */
    val payDay: LocalDate,
)

/** Money from an employer's account that no payslip explains. [accountId] is null for an account that isn't known. */
data class UnexplainedPay(
    val subject: String,
    val transaction: Long,
    val date: LocalDate,
    val accountId: Long?,
    val account: String,
    val asset: String,
    val amount: BigDecimal,
)

internal data class PayslipPeriod(
    val record: Long,
    val subject: String,
    val firstDate: LocalDate,
    val lastDate: LocalDate,
    val yearStart: LocalDate,
    val payDay: LocalDate,
)

/** Every record that states a pay period, once for each job that its figures are of. */
internal suspend fun LedgerDatabase.payslipPeriods(): List<PayslipPeriod> {
    val decided = decisionsInForce().records
    return read.reconciliationQueries.payPeriods().awaitAsList().map {
        PayslipPeriod(
            it.record_id,
            it.subject,
            LocalDate.parse(it.first_date),
            LocalDate.parse(it.last_date),
            LocalDate.parse(it.year_start),
            LocalDate.parse(decided[it.record_id]?.time?.value?.date ?: it.event_date),
        )
    }
}

/**
 * The payslips that are missing, from the periods of those that are here (ui/pay.md, "When things aren't normal"). Pay by
 * the month is missing every month that was skipped. Weekly pay may be fortnightly or four-weekly, so a payslip is missing
 * only where a step is longer than those around it. One whose period isn't known fills the hole that its pay day falls in,
 * and a person can say that there was none (`RequestDecision.NoPayslip`).
 */
suspend fun LedgerDatabase.missingPayslips(): List<MissingPayslip> {
    val periods = payslipPeriods()
    val subjects = periods.associate { it.record to it.subject }
    val none =
        read.reconciliationQueries.noPayslipsInForce().awaitAsList().mapNotNull {
            val subject = subjects[it.record_id] ?: return@mapNotNull null
            Triple(subject, LocalDate.parse(it.first_date), LocalDate.parse(it.last_date))
        }
    return periods.groupBy { it.subject }.flatMap { [subject, payslips] ->
        val numbered = payslips.filter { it.kind != null }
        val unnumbered = payslips.filter { it.kind == null }
        numbered
            .groupBy { checkNotNull(it.kind) }
            .flatMap { [kind, ofKind] ->
                val ordered = ofKind.distinctBy { it.firstDate }.sortedWith(compareBy({ it.firstDate }, { it.payDay }))
                if (kind == PayKind.MONTH) missingMonths(ordered) else missingWeeks(ordered)
            }.distinctBy { it.yearStart to it.firstDate }
            .filter { missing ->
                val span = missing.firstDate..missing.lastDate
                unnumbered.none { it.payDay in span || abs(it.payDay.daysUntil(missing.payDay)) <= PAY_DAY_SLACK_DAYS } &&
                    numbered.none { it.firstDate <= missing.lastDate && it.lastDate >= missing.firstDate } &&
                    none.none { it.first == subject && it.second <= missing.lastDate && it.third >= missing.firstDate }
            }.sortedBy { it.firstDate }
    }
}

/**
 * The payments from an employer's account that aren't on a payslip. An employer's account is the one that gives the most on
 * a payslip. A page about one payslip asks for the days [near] it, as there are far fewer of those than of all.
 */
suspend fun LedgerDatabase.unexplainedPay(near: ClosedRange<LocalDate>? = null): List<UnexplainedPay> {
    val periods = payslipPeriods()
    if (periods.isEmpty()) return emptyList()
    val subjects = periods.associate { it.record to it.subject }
    val subjectOfTransaction =
        read.reconciliationQueries
            .payslipMatches()
            .awaitAsList()
            .mapNotNull { match -> subjects[match.record_id]?.let { match.transaction_id to it } }
            .toMap()
    val legs =
        if (near == null) {
            read.reconciliationQueries.payLegs().awaitAsList()
        } else {
            read.reconciliationQueries
                .payLegsBetween(near.start.toString(), near.endInclusive.toString()) {
                    id,
                    transaction,
                    account,
                    amount,
                    asset,
                    accountId,
                    date,
                    payslip,
                    ->
                    PayLegs(id, transaction, account, amount, asset, accountId, date, payslip)
                }.awaitAsList()
        }
    val employers =
        legs
            .filter { it.payslip }
            .groupBy { it.transaction_id }
            .mapNotNull { [transaction, ofTransaction] ->
                val giver = ofTransaction.minBy { BigDecimal(it.amount) }
                if (BigDecimal(giver.amount) >= BigDecimal.ZERO || giver.account == UNIDENTIFIED) return@mapNotNull null
                val subject = subjectOfTransaction[transaction] ?: return@mapNotNull null
                payAccount(giver.account_id, giver.account) to subject
            }.toMap()
    return legs
        .groupBy { it.transaction_id }
        .values
        .filter { ofTransaction -> ofTransaction.none { it.payslip } && ofTransaction.any { BigDecimal(it.amount) > BigDecimal.ZERO } }
        .flatMap { ofTransaction ->
            ofTransaction.mapNotNull { leg ->
                val amount = BigDecimal(leg.amount)
                val subject = employers[payAccount(leg.account_id, leg.account)]
                if (subject == null || amount >= BigDecimal.ZERO) return@mapNotNull null
                UnexplainedPay(
                    subject,
                    leg.transaction_id,
                    LocalDate.parse(leg.event_date),
                    leg.account_id,
                    leg.account,
                    leg.asset,
                    -amount,
                )
            }
        }.sortedWith(compareBy({ it.subject }, { it.date }, { it.transaction }))
}

/** See `RequestDecision.NoPayslip`: the decision is about the payslip before the hole. */
internal suspend fun LedgerDatabase.sayNoPayslip(
    record: Long,
    from: LocalDate,
    through: LocalDate,
    at: ChangeStamp,
): Long {
    require(from <= through) { "The days end before they start" }
    requireNotNull(read.reconciliationQueries.payPeriodOfRecord(record).awaitAsOneOrNull()) { "That record isn't a payslip" }
    return decideShown(at, listOf(record)) { change ->
        newDecision(change, record).also { write.reconciliationQueries.sayNoPayslip(it, from.toString(), through.toString()) }
    }
}

/** A known account by its id, so that a renamed one stays one; any other by the words that legs name it with. */
private data class PayAccount(
    val id: Long?,
    val text: String?,
)

private fun payAccount(
    id: Long?,
    text: String,
) = PayAccount(id, text.takeIf { id == null })

private enum class PayKind { MONTH, WEEK }

/** Null for a payslip that only says its pay day, which counts no periods. */
private val PayslipPeriod.kind: PayKind?
    get() =
        when {
            lastDate == firstDate.plus(ONE_MONTH).minus(1, DateTimeUnit.DAY) -> PayKind.MONTH
            firstDate.daysUntil(lastDate) >= DAYS_PER_WEEK - 1 -> PayKind.WEEK
            else -> null
        }

/** The year start of [date], counted as [known] is. */
private fun yearStartOf(
    known: LocalDate,
    date: LocalDate,
): LocalDate {
    val sameYear = known.plus(DatePeriod(years = date.year - known.year))
    return if (sameYear <= date) sameYear else sameYear.minus(1, DateTimeUnit.YEAR)
}

private fun missingMonths(payslips: List<PayslipPeriod>): List<MissingPayslip> =
    payslips.zipWithNext().flatMap { [before, after] ->
        val months =
            (after.firstDate.year - before.firstDate.year) * MONTHS_PER_YEAR +
                (after.firstDate.month.ordinal - before.firstDate.month.ordinal)
        (1 until months).map { count ->
            val first = before.firstDate.plus(DatePeriod(months = count))
            MissingPayslip(
                before.subject,
                before.record,
                first,
                first.plus(ONE_MONTH).minus(1, DateTimeUnit.DAY),
                yearStartOf(before.yearStart, first),
                before.payDay.plus(DatePeriod(months = count)),
            )
        }
    }

private fun missingWeeks(payslips: List<PayslipPeriod>): List<MissingPayslip> {
    // Within a year the periods say how far apart two are; across its end, only the pay days do.
    val steps =
        payslips.zipWithNext { before, after ->
            val days =
                if (before.yearStart == after.yearStart) {
                    before.firstDate.daysUntil(after.firstDate)
                } else {
                    before.payDay.daysUntil(after.payDay)
                }
            (days + DAYS_PER_WEEK / 2) / DAYS_PER_WEEK
        }
    return payslips.zipWithNext().flatMapIndexed { index, [before, _] ->
        val cadence = listOfNotNull(steps.getOrNull(index - 1), steps.getOrNull(index + 1)).maxOrNull() ?: steps[index]
        if (cadence <= 0) return@flatMapIndexed emptyList()
        generateSequence(cadence) { it + cadence }
            .takeWhile { it < steps[index] }
            .map { count ->
                val payDay = before.payDay.plus(count * DAYS_PER_WEEK, DateTimeUnit.DAY)
                val yearStart = yearStartOf(before.yearStart, payDay)
                val first =
                    if (yearStart == before.yearStart) {
                        before.firstDate.plus(count * DAYS_PER_WEEK, DateTimeUnit.DAY)
                    } else {
                        yearStart.plus(yearStart.daysUntil(payDay) / DAYS_PER_WEEK * DAYS_PER_WEEK, DateTimeUnit.DAY)
                    }
                MissingPayslip(
                    before.subject,
                    before.record,
                    first,
                    first.plus(before.firstDate.daysUntil(before.lastDate), DateTimeUnit.DAY),
                    yearStart,
                    payDay,
                )
            }.toList()
    }
}

private val ONE_MONTH = DatePeriod(months = 1)
private const val DAYS_PER_WEEK = 7
private const val MONTHS_PER_YEAR = 12

// How far a pay day moves from its usual day: a weekend or a bank holiday.
private const val PAY_DAY_SLACK_DAYS = 3
