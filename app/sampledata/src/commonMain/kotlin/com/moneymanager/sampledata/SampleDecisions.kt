@file:Suppress("MagicNumber") // Made-up amounts and days are the data itself.

package com.moneymanager.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.EventTime
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision

/** What a person does about what files say: void, correct, refund, answer a gap, link a comparison's account and remove. */
internal suspend fun SampleContext.addDecisions() {
    val gapRecord = record(EXCHANGE_FILE, "Withdrawal of ETH")
    val ether =
        checkNotNull(
            database.read.ledgerQueries
                .transactionLegsWithAccounts(transactionOf(gapRecord))
                .awaitAsList()
                .first { it.account_id != null }
                .asset_id,
        )
    apply(
        ImportRequest(
            time = now,
            decisions =
                listOf(
                    RequestDecision.Void(record(MONZO_FILE, "Coffee charged twice"), "Charged twice"),
                    RequestDecision.CorrectDescription(record(MONZO_FILE, "Plants and pots"), "Plants and a bird table"),
                    RequestDecision.Refund(record(MONZO_FILE, "Kettle refund"), record(MONZO_FILE, "Kettle")),
                    RequestDecision.AnswerGap(
                        gapRecord,
                        ANSWERED_GAP,
                        listOf(
                            AnswerLine(AnswerAccount.Fees(account("Coinvault Exchange")), ether, BigDecimal("0.001")),
                            AnswerLine(AnswerAccount.New("Paper Wallet"), ether, BigDecimal("0.099")),
                        ),
                    ),
                    RequestDecision
                        .LinkComparisonAccount(COMPARISON, "Coinvault Exchange", AnswerAccount.Known(account("Coinvault Exchange"))),
                    RequestDecision.NothingMissing(record(EXCHANGE_FILE, "Withdrawal of BTC again"), CLOSED_GAP),
                    RequestDecision.Adopt(record(COMPARISON_FILE, "Referral reward")),
                    // The shop on each bank is a different payment.
                    RequestDecision.SameEvent(record(MONZO_FILE, "Weekly shop"), record(SANTANDER_FILE, TESCO_PAYMENT), same = false),
                    RequestDecision.CorrectDate(record(MONZO_FILE, "Morning coffee"), EventTime.DateOnly(dates.daysAgo(59))),
                    RequestDecision.CorrectAmounts(cardAmounts()),
                ),
        ),
    )
}

private const val TESCO_PAYMENT = "CARD PAYMENT TO TESCO STORES,27.00 GBP, RATE 1.00/GBP"

/** Both lines of the card's one payment, as a person would correct an amount that was read wrongly. */
private suspend fun SampleContext.cardAmounts(): Map<Long, BigDecimal> =
    database.read.ledgerQueries
        .recordLines(record(CARD_FILE))
        .awaitAsList()
        .associate { it.id to BigDecimal(if (it.standing == "OWN") "-25.00" else "25.00") }
