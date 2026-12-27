package com.moneymanager.importengineapi

enum class QuestionKind {
    WHOSE_ACCOUNT,
    WHICH_ASSET,
    GAP,
    SAME_EVENT,
    SAME_ACCOUNT,
    SET_ASIDE,
    UNREADABLE,
    NOT_LISTED,
    LOST_DECISION,
    PAY,
    SOURCE,
}

/** A question by what it is asked about, in words that stay when a source is read again. It has no ids. */
data class QuestionRef(
    val kind: QuestionKind,
    val subject: String,
)
