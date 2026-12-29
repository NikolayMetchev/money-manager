package com.moneymanager.presenter.checks

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.importengineapi.BalanceBreak
import com.moneymanager.importengineapi.BalancePoint
import com.moneymanager.presenter.core.AccountQuestionsRef
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.CoverageGap
import com.moneymanager.presenter.imports.CoverageRef
import com.moneymanager.presenter.imports.periodText
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.query.CheckLeg
import com.moneymanager.query.UncountedRecord

/** Something that only a comparison has, on the account of a break. */
internal data class OnlyInComparison(
    val comparison: String,
    val record: Long,
    val date: String,
    val amount: BigDecimal,
    val words: String,
)

/** What a break is looked for in. */
internal class BreakFacts(
    val account: Long?,
    val broken: BalanceBreak,
    val legs: List<CheckLeg>,
    val uncounted: List<UncountedRecord>,
    val comparisons: List<OnlyInComparison>,
    /** The points of the whole check, to see whether it is right again later. */
    val points: List<BalancePoint>,
    /** The days between the two balances that no source covers. */
    val gaps: List<CoverageGap> = emptyList(),
)

/**
 * The things that each explain the whole of a break by themselves, in the order they are shown. Several amounts are never
 * added up to reach it: among fifty payments some always add up to anything.
 */
internal fun findings(
    facts: BreakFacts,
    amountText: (BigDecimal) -> String,
): List<Finding> {
    // How much our balance grew beyond theirs.
    val excess = -facts.broken.change
    val lacking = facts.broken.change
    val first = dayOf(facts.broken.after.time).toString()
    val last = dayOf(facts.broken.at.time).toString()
    val found = mutableListOf<Finding>()

    facts.uncounted
        .firstOrNull { it.amount.sameAs(lacking) && it.date > first && it.date <= last }
        ?.let {
            val ref = facts.account?.let(::AccountQuestionsRef)
            found += Finding("${amountText(it.amount.abs())} of ${it.description}, ${dayText(it.date)}, isn't counted yet", ref)
        }

    val exactly = facts.legs.filter { it.amount.sameAs(excess) }
    // What these two look at is what [candidates] gives, whose descriptions are read.
    if (exactly.isNotEmpty()) {
        val leg = exactly.first()
        val twice = exactly.count { it.description == leg.description } > 1
        val says =
            if (twice) {
                "${leg.description}, ${amountText(leg.amount.abs())}, is there twice"
            } else {
                "Without ${leg.description}, ${amountText(leg.amount.abs())}, it would agree"
            }
        found += Finding(says, TransactionRef(leg.transaction, leg.id))
    }

    facts.legs.firstOrNull { (it.amount + it.amount).sameAs(excess) }?.let {
        found +=
            Finding(
                "It would agree if ${it.description}, ${amountText(it.amount.abs())}, had gone the other way",
                TransactionRef(it.transaction, it.id),
            )
    }

    facts.comparisons
        .firstOrNull { it.amount.sameAs(lacking) && it.date > first && it.date <= last }
        ?.let {
            found +=
                Finding(
                    "${it.comparison} has ${amountText(it.amount.abs())} on ${dayText(it.date)}, and we don't",
                    ComparedEventRef(it.comparison, it.record),
                )
        }

    facts.points
        .firstOrNull { it.time > facts.broken.at.time && it.difference.sameAs(facts.broken.after.difference) }
        ?.let {
            found +=
                Finding(
                    "It is right again on ${dayText(it.time)}, so something was counted a few days early or late, " +
                        "or the balance of ${dayText(facts.broken.at.time)} was misread",
                )
        }
    if (facts.gaps.isNotEmpty()) {
        val days = facts.gaps.joinToString(" and ") { periodText(it) }
        found += Finding("Nothing covers $days", CoverageRef)
    }
    return found
}

/** The amounts of a break that could by themselves be its whole [excess], so that a finding may name them. */
internal fun candidates(
    legs: List<CheckLeg>,
    excess: BigDecimal,
): List<CheckLeg> = legs.filter { it.amount.sameAs(excess) || (it.amount + it.amount).sameAs(excess) }

internal fun BigDecimal.sameAs(other: BigDecimal): Boolean = compareTo(other) == 0
