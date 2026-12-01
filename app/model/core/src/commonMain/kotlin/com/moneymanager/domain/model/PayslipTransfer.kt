package com.moneymanager.domain.model

import kotlin.time.Instant

/**
 * One transfer of a payslip: a transfer carrying the [WellKnownIds.PAYSLIP_ATTR_TYPE_NAME] attribute, whichever
 * strategy (or person) booked it.
 *
 * @property employment The employment it pays, as the attribute names it (`<employer> #<employee number>`).
 * @property line Which line of the payslip it is, or null when its `payslip-line` attribute is missing or unknown.
 * @property period The tax period (`Week 12`, `Month 8`), or blank.
 * @property excluded It is excluded from balances (an earnings line, which the gross pay already counts).
 * @property observationCount How many records observe its transaction: more than one when another source, such as the
 *   bank's statement of the net pay, records it too.
 */
data class PayslipTransfer(
    val transferId: TransferId,
    val timestamp: Instant,
    val description: String,
    val sourceAccountId: AccountId,
    val sourceAccountName: String,
    val targetAccountId: AccountId,
    val targetAccountName: String,
    val amount: Money,
    val employment: String,
    val line: PayslipLine?,
    val period: String,
    val excluded: Boolean,
    val observationCount: Int,
)
