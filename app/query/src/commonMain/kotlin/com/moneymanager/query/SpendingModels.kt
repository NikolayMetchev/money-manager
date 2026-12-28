package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetName
import kotlinx.datetime.LocalDate

/** The days from [from] to [to], both included. */
data class DateSpan(
    val from: LocalDate,
    val to: LocalDate,
) {
    operator fun contains(day: LocalDate): Boolean = day in from..to
}

/** What came in and went out for one category in one asset. [category] is null for what has none yet. */
data class SpendingLine(
    val category: Long?,
    val asset: AssetName,
    val cameIn: BigDecimal,
    val wentOut: BigDecimal,
    /** How much was taken off [wentOut] because it came back. */
    val refunded: BigDecimal = BigDecimal.ZERO,
    val payments: Int = 0,
)

/** What the payslips of one job put into our accounts, where a person hasn't given them a category. */
data class SpendingPay(
    val subject: String,
    val employer: String,
    val asset: AssetName,
    val gross: BigDecimal,
    val deductions: BigDecimal,
    /** What each of our accounts received. */
    val into: List<Pair<AccountName, BigDecimal>>,
    /** The transaction of each payslip. */
    val payslips: List<Long>,
) {
    val cameIn: BigDecimal get() = into.fold(BigDecimal.ZERO) { sum, [_, amount] -> sum + amount }
}

data class SpendingPeriod(
    val span: DateSpan,
    /** Without the pay, which is in [pay]. */
    val lines: List<SpendingLine>,
    val pay: List<SpendingPay>,
)

/** One of ours whose payments don't cover a period. */
data class DataGap(
    val account: AccountName,
    /** The first or last day it has a payment. */
    val day: LocalDate,
    /** It has nothing after [day], rather than nothing before it. */
    val endsEarly: Boolean,
)

/** What may be missing from the figures of a period. */
data class SpendingGaps(
    val accounts: List<DataGap>,
    /** Events of the period that were read and aren't counted yet. */
    val uncounted: Int,
    /** Our own accounts that the filter by person leaves out: with no owner, and of other people. */
    val noOwner: Int,
    val others: Int,
)

/** The account on the other side of some payments, and what they came to. */
data class SpendingPaid(
    val account: AccountName,
    val asset: AssetName,
    val payments: Int,
    val cameIn: BigDecimal,
    val wentOut: BigDecimal,
    val refunded: BigDecimal,
)

/** A payment that has no category, from the side of what it did to what we hold. */
data class UnexplainedPayment(
    val transaction: Long,
    /** What a decision about it is made of. */
    val record: Long,
    val date: LocalDate,
    val description: String,
    val asset: AssetName,
    /** Above zero: what went out, or what came in. */
    val amount: BigDecimal,
    /** Money came in from an account that was paid before, so it may be a refund. */
    val paidBefore: Boolean = false,
)

/** The payments without a category to or from one account. */
data class UnexplainedGroup(
    val account: AccountName,
    /** Money that went out, rather than came in. */
    val wentOut: Boolean,
    /** Newest first. */
    val payments: List<UnexplainedPayment>,
    /** What the latest earlier payment to the same account was given. */
    val suggestion: CategoryName?,
    /** What a bank calls most of these payments, or null if none says. */
    val bank: BankCategory? = null,
)

/** The attribute that holds what a bank calls a payment. */
const val BANK_CATEGORY = "Bank's category"

/** What a bank calls a payment, in its own words. */
data class BankCategory(
    val words: String,
    /** Who says it: the institution, else the strategy that read it. */
    val saidBy: String,
    /** The one category of that name, if there is exactly one. */
    val category: CategoryName?,
)
