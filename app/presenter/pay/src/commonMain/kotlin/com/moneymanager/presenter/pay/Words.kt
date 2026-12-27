package com.moneymanager.presenter.pay

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.figure
import com.moneymanager.query.PayProblem
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month

/** Money on a pay page: it stands where it says which way it went, so it has no sign but a minus. */
internal fun money(
    value: BigDecimal,
    asset: AssetName,
): Figure = figure(value, asset.symbol, asset.decimals ?: MONEY_DECIMALS, Signs.BALANCE)

internal fun Amount.figure(): Figure = money(value, asset)

/** The number alone, for a column that names its asset once. */
fun number(
    value: BigDecimal,
    asset: AssetName,
): String = money(value, asset).number

private const val MONEY_DECIMALS = 2

/** "2025/26", or "2025" for a year that starts in January. */
fun yearName(start: LocalDate): String =
    if (start.month == Month.JANUARY) start.year.toString() else "${start.year}/${(start.year + 1).toString().takeLast(2)}"

internal fun jobName(
    employer: String,
    employee: String,
): String = if (employee.isEmpty()) employer else "$employer, employee $employee"

/** A problem in the few words of a list. */
fun problemWords(problem: PayProblem): String =
    when (problem) {
        PayProblem.Missing -> {
            "Missing"
        }

        is PayProblem.PaidNoPayslip -> {
            "Paid, and no payslip"
        }

        PayProblem.NotAtBank -> {
            "Not at the bank"
        }

        is PayProblem.BankDiffers -> {
            val more = problem.difference.value > BigDecimal.ZERO
            val amount = number(if (more) problem.difference.value else -problem.difference.value, problem.difference.asset)
            "$amount ${if (more) "more" else "less"} at the bank"
        }

        is PayProblem.TotalsDiffer -> {
            "Totals differ"
        }

        is PayProblem.NoTotals -> {
            "No totals so far"
        }

        is PayProblem.TaxDiffers -> {
            "Tax differs"
        }

        is PayProblem.NoDocument -> {
            "No ${problem.name}"
        }

        PayProblem.Twice -> {
            "Twice?"
        }
    }
