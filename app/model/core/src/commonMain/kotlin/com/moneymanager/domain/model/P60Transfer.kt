package com.moneymanager.domain.model

import kotlin.time.Instant

/**
 * One figure of a P60: a transfer carrying the [WellKnownIds.P60_ATTR_TYPE_NAME] attribute.
 *
 * @property employment The employment it certifies, as the attribute names it (`<employer> #<employee number>`).
 * @property taxYear The year its tax year starts in (`2024` for 2024-25): a P60 is dated the 5 April that year ends on.
 * @property line Which figure it is, or null when its `p60-line` attribute is missing or unknown.
 * @property taxCode The tax code the year ended on, or blank.
 * @property niLetter The National Insurance table letter, or blank.
 * @property niBands Earnings at the LEL, up to the PT and up to the UEL (`6396/6000/36000`), or blank.
 */
data class P60Transfer(
    val transferId: TransferId,
    val timestamp: Instant,
    val description: String,
    val sourceAccountId: AccountId,
    val sourceAccountName: String,
    val targetAccountId: AccountId,
    val targetAccountName: String,
    val amount: Money,
    val employment: String,
    val taxYear: Int,
    val line: P60Line?,
    val taxCode: String,
    val niLetter: String,
    val niBands: String,
)
