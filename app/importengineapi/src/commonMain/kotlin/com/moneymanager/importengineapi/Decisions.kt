package com.moneymanager.importengineapi

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.EventTime
import com.moneymanager.observationmatcher.ChosenFact
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** The category that payments are given. */
sealed interface CategoryChoice {
    data class Existing(
        val category: Long,
    ) : CategoryChoice

    /**
     * One that a person typed, which is part of [parent] or at the top. It is made with the save. One of the same name in the
     * same place is that one, so two groups of a request make one category.
     */
    data class Named(
        val name: String,
        val parent: Long? = null,
    ) : CategoryChoice
}

/** A decision about records, saved with the rest of a request. */
sealed interface RequestDecision {
    data class CorrectAmounts(
        val amounts: Map<Long, BigDecimal>,
    ) : RequestDecision

/** A line is really about another account, which may be one that is named for the first time. */
    data class CorrectAccount(
        val line: Long,
        val account: AnswerAccount,
    ) : RequestDecision

    data class CorrectAsset(
        val line: Long,
        val asset: Long,
    ) : RequestDecision

    data class SetAttribute(
        val records: List<Long>,
        val name: String,
        val value: String,
    ) : RequestDecision

    data class RemoveAttribute(
        val records: List<Long>,
        val name: String,
    ) : RequestDecision

    /** Gives the category, or with null none. */
    data class Categorise(
        val records: List<Long>,
        val category: CategoryChoice?,
    ) : RequestDecision {
        constructor(records: List<Long>, category: Long?) : this(records, category?.let(CategoryChoice::Existing))
    }

    /** The event did happen, though its source says declined. */
    data class Happened(
        val record: Long,
    ) : RequestDecision

    data class CorrectDate(
        val record: Long,
        val time: EventTime,
    ) : RequestDecision

    data class CorrectDescription(
        val record: Long,
        val description: String,
    ) : RequestDecision

    data class Believe(
        val record: Long,
        val fact: ChosenFact,
    ) : RequestDecision

    data class SameEvent(
        val record: Long,
        val other: Long,
        val same: Boolean,
    ) : RequestDecision

    data class Void(
        val record: Long,
        val reason: String,
    ) : RequestDecision

    data class Withdraw(
        val decision: Long,
    ) : RequestDecision

    /** Nobody knows what the difference between the amounts of the event of [record] was. */
    data class DifferenceUnknown(
        val record: Long,
    ) : RequestDecision

    /**
     * Makes a decision that lost its target again, about [record], and withdraws the old one. A decision about an amount or
     * an account takes the [line] of the record that it is about, else the one like the line it was about. One about two
     * records takes the [other], else the one it was about, if that is still there.
     */
    data class Reapply(
        val decision: Long,
        val record: Long,
        val line: Long? = null,
        val other: Long? = null,
    ) : RequestDecision

    /** A decision that was forgotten or made again lost its target, and waits for a person as it did. Only an undo asks it. */
    data class LoseAgain(
        val content: String,
    ) : RequestDecision

    /** Decides again what a withdrawn decision decided, as a new decision. */
    data class DecideAgain(
        val decision: Long,
    ) : RequestDecision

    /** Leaves a question as it is: nothing is wrong. */
    data class CloseQuestion(
        val question: QuestionRef,
    ) : RequestDecision

    /** The event of [refund] refunds (or doesn't) the event of [purchase]. */
    data class Refund(
        val refund: Long,
        val purchase: Long,
        val refunds: Boolean = true,
    ) : RequestDecision

    /** There was no payslip for the days [from] to [through], after the payslip of [record]: unpaid leave, say. */
    data class NoPayslip(
        val record: Long,
        val from: LocalDate,
        val through: LocalDate,
    ) : RequestDecision

    /** Answers the [gap] of [record] with lines a person typed, or a suggestion's. */
    data class AnswerGap(
        val record: Long,
        val gap: String,
        val lines: List<AnswerLine>,
    ) : RequestDecision

    /** Nothing is missing from the [gap] of [record]. */
    data class NothingMissing(
        val record: Long,
        val gap: String,
    ) : RequestDecision

    /** The comparison's account [name] is our [account], which may be one that is named for the first time. */
    data class LinkComparisonAccount(
        val comparison: String,
        val name: String,
        val account: AnswerAccount,
    ) : RequestDecision

    /** The comparison's account [name] is none of ours. */
    data class NoComparisonAccount(
        val comparison: String,
        val name: String,
    ) : RequestDecision

    /** We lack this event of a comparison, so it counts. */
    data class Adopt(
        val record: Long,
    ) : RequestDecision

    /** The line is one side of an exchange: what is exchanged needn't add up. It is said of both sides. */
    data class Exchanged(
        val line: Long,
    ) : RequestDecision

    /** Our [account] is worth [amount] of [asset] at [worthAt]: a house, say, which no source values. */
    data class TypeWorth(
        val account: Long,
        val asset: Long,
        val amount: BigDecimal,
        val worthAt: Instant,
    ) : RequestDecision
}
