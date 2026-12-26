package com.moneymanager.pages.pay

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.AnswerAccount
import com.moneymanager.core.engine.TypedLine
import com.moneymanager.core.engine.TypedPart
import com.moneymanager.core.engine.TypedRecord
import com.moneymanager.core.engine.TypedTotal
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.LineFigure
import com.moneymanager.core.model.PayPeriod
import com.moneymanager.core.model.TransactionIdentifier
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.PayFigures
import com.moneymanager.core.queries.PayLineKind
import com.moneymanager.core.strategy.TypedPay
import com.moneymanager.core.strategy.TypedPayKind
import com.moneymanager.core.strategy.TypedPayLine
import com.moneymanager.core.strategy.TypedPayTotal
import com.moneymanager.pages.parts.typedDate
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

private const val DAYS_PER_WEEK = 7

/** Which way a line goes in the ledger: what leaves an account is negative. */
private fun booked(
    kind: PayLineKind,
    amount: BigDecimal,
): BigDecimal =
    when (kind) {
        PayLineKind.DEDUCTION, PayLineKind.ON_TOP -> amount
        PayLineKind.EARNING, PayLineKind.NOT_PAY, PayLineKind.GIVEN_UP, PayLineKind.REFUND -> -amount
    }

/** A line of the ledger. [account] is empty for the net pay, which goes where the bank says. */
private data class Booked(
    val account: String,
    val amount: BigDecimal,
    val figure: String,
    val description: String,
    val also: String = "",
)

/** What is paid on top leaves the employer as well, under the same words. */
private fun PayForm.booked(): List<Booked> {
    val employerAccount = lines.firstOrNull { it.kind == PayLineKind.EARNING }?.account ?: employer
    val lines =
        lines.flatMap { line ->
            val amount = booked(line.kind, checkNotNull(PayForm.value(line.amount)))
            val own = Booked(line.account, amount, line.figure, line.description, line.also)
            if (line.kind == PayLineKind.ON_TOP) listOf(own, Booked(employerAccount, -amount, "", line.description)) else listOf(own)
        }
    return lines + Booked("", net, "", "")
}

private fun PayForm.payDay(today: LocalDate): LocalDate = checkNotNull(typedDate(date, today))

/** The days that the payslip is for, from its month or week. */
private fun PayForm.payPeriod(day: LocalDate): PayPeriod {
    missing?.let { return PayPeriod(it.first, it.second, yearStart) }
    val number = period.trim().toIntOrNull() ?: return PayPeriod(day, day, yearStart)
    return if (weekly) {
        val first = yearStart.plus((number - 1) * DAYS_PER_WEEK, DateTimeUnit.DAY)
        PayPeriod(first, first.plus(DAYS_PER_WEEK - 1, DateTimeUnit.DAY), yearStart)
    } else {
        val first = yearStart.plus(DatePeriod(months = number - 1))
        PayPeriod(first, first.plus(DatePeriod(months = 1)).minus(1, DateTimeUnit.DAY), yearStart)
    }
}

private fun PayForm.periodName(): String =
    period
        .trim()
        .toIntOrNull()
        ?.let { "${if (weekly) "Week" else "Month"} $it" }
        .orEmpty()

/** A total is printed as pay, and the ledger writes what leaves the employer as negative. */
private fun signedTotal(
    figure: String,
    amount: BigDecimal,
): BigDecimal = if (PayFigures.leavesEmployer(figure)) -amount else amount

private fun PayForm.answer(name: String): AnswerAccount {
    if (name.isEmpty()) return AnswerAccount.Unknown
    val known = accounts.firstOrNull { it.name == name }?.key as? AccountKey.Linked
    return known?.let { AnswerAccount.Known(it.id) } ?: AnswerAccount.New(name)
}

/** The record that a person typed, as the engine takes it. */
internal fun PayForm.typedRecord(today: LocalDate): TypedRecord {
    val assetId = (asset.key as AssetKey.Linked).id
    val day = payDay(today)
    val totalDay = if (document) yearStart.plus(DatePeriod(years = 1)).minus(1, DateTimeUnit.DAY) else day
    val typedLines =
        if (document) {
            emptyList()
        } else {
            booked()
                .groupBy { it.account }
                .map { [account, parts] ->
                    val sum = parts.fold(BigDecimal.ZERO) { total, part -> total + part.amount }
                    if (account.isEmpty()) {
                        TypedLine(AnswerAccount.Unknown, assetId, sum)
                    } else {
                        TypedLine(
                            answer(account),
                            assetId,
                            sum,
                            parts =
                                parts.map {
                                    TypedPart(
                                        it.description.ifBlank { it.figure.ifBlank { "Pay" } },
                                        it.amount,
                                        listOf(it.figure, it.also)
                                            .filter(String::isNotBlank)
                                            .map { figure -> LineFigure(subject, figure) },
                                    )
                                },
                        )
                    }
                }.filter { it.amount.compareTo(BigDecimal.ZERO) != 0 }
        }
    val typedTotals =
        totals.mapNotNull { total ->
            PayForm.value(total.amount)?.let {
                TypedTotal(
                    answer(total.account),
                    assetId,
                    signedTotal(total.figure, it),
                    LineFigure(subject, total.figure),
                    yearStart,
                    totalDay,
                )
            }
        }
    val attributes =
        listOfNotNull(
            "Employment" to subject,
            taxCode.trim().takeIf { it.isNotEmpty() }?.let { "Tax code" to it },
            if (document) {
                "Tax year end" to totalDay.year.toString()
            } else {
                periodName().takeIf { it.isNotEmpty() }?.let {
                    "Pay period" to it
                }
            },
        ).toMap()
    return TypedRecord(
        time = EventTime.DateOnly(totalDay),
        description = "${if (document) title else "Payslip"} $employer",
        lines = typedLines,
        attributes = attributes,
        totals = typedTotals,
        identifiers =
            setOf(
                if (document) {
                    TransactionIdentifier("P60", "$subject ${totalDay.year}")
                } else {
                    TransactionIdentifier("Payslip", "$subject $day")
                },
            ),
        payPeriod = if (document) null else payPeriod(day),
        key = (mode as? FormMode.Change)?.key,
    )
}

/** The page of the file as a person typed it, for the "Typed pay" strategy to read back. */
internal fun PayForm.typedPage(today: LocalDate): List<String> {
    val day = payDay(today)
    val totalDay = if (document) yearStart.plus(DatePeriod(years = 1)).minus(1, DateTimeUnit.DAY) else day
    val number = period.trim().toIntOrNull()
    val currency = asset.symbol
    return TypedPay(
        kind = if (document) TypedPayKind.P60 else TypedPayKind.PAYSLIP,
        employer = employer,
        employee = employee,
        date = totalDay,
        lines =
            if (document) {
                emptyList()
            } else {
                booked().map { TypedPayLine(it.amount, currency, it.account, it.figure, it.description, it.also) }
            },
        totals =
            totals.mapNotNull { total ->
                PayForm.value(total.amount)?.let {
                    TypedPayTotal(signedTotal(total.figure, it), currency, total.account, total.figure, yearStart, totalDay)
                }
            },
        month = number.takeIf { !document && !weekly },
        week = number.takeIf { !document && weekly },
        yearStart = "${yearStart.month.ordinal.plus(1).toString().padStart(2, '0')}-${yearStart.day.toString().padStart(2, '0')}",
        details = if (taxCode.isBlank()) emptyMap() else mapOf("Tax code" to taxCode.trim()),
    ).page()
}
