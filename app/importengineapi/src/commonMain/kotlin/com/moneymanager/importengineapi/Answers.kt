package com.moneymanager.importengineapi

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.serialization.Serializable

/** The account of a line a person types. */
@Serializable
sealed interface AnswerAccount {
    /** An account the database has. */
    @Serializable
    data class Known(
        val account: Long,
    ) : AnswerAccount

    /** An account the answer names for the first time. */
    @Serializable
    data class New(
        val name: String,
    ) : AnswerAccount

    /** Where the fees of this account go. If it has no fee account yet, the answer opens it. */
    @Serializable
    data class Fees(
        val account: Long,
    ) : AnswerAccount

    /** Where the fees of an account go that the answer names, and that may not be there yet. Both are made with it. */
    @Serializable
    data class NewFees(
        val name: String,
    ) : AnswerAccount

    /** Nobody knows where it went. It stays on Unidentified. */
    @Serializable
    data object Unknown : AnswerAccount
}

/** One amount of an answer. Every line of an answer is a claim, as a person is not the account's statement. */
data class AnswerLine(
    val account: AnswerAccount,
    val asset: Long,
    val amount: BigDecimal,
)
