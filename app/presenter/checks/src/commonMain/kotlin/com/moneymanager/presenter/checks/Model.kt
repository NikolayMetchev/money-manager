package com.moneymanager.presenter.checks

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.transactions.PaymentForm

/**
 * One thing that was compared: an account in one asset, a comparison, or a tax year of a job. [says] is how it
 * differs, and is empty if it agrees.
 */
data class CheckLine(
    val ref: PageRef?,
    val title: String,
    val about: String,
    val says: String = "",
) {
    val agrees: Boolean get() = says.isEmpty()
}

/** What was worked out of one kind, those that don't agree first. */
data class CheckPart(
    val lines: List<CheckLine>,
) {
    val differing: List<CheckLine> get() = lines.filterNot { it.agrees }
    val agreeing: List<CheckLine> get() = lines.filter { it.agrees }
}

/** The number at the top: of what was compared, how much doesn't agree. */
fun headline(parts: List<CheckPart>): String {
    val all = parts.sumOf { it.lines.size }
    val differ = parts.sumOf { it.differing.size }
    return when {
        all == 0 -> "Nothing to check yet"
        differ == 0 && all == 1 -> "It agrees"
        differ == 0 -> "All $all agree"
        else -> "$differ of $all ${if (differ == 1) "doesn't" else "don't"} agree"
    }
}

/** A balance that a statement states, which leads to where it was read. */
data class StatedBalance(
    val title: String,
    val balance: Figure,
    /** The line that states it, to open it at its row: if a list states it by leaving it out, a line of that list. */
    val line: Long?,
    /** Its figure as it would be typed, if one line states it, so that a misread one can be corrected. */
    val typed: String? = null,
)

/** One of our amounts between two statements, with our balance after it. */
data class BreakRow(
    val transaction: Long,
    val leg: Long,
    val date: String,
    val description: String,
    val amount: Figure,
    val after: String,
)

/** One thing that explains a whole difference by itself. It is only ever a hint, and leads to where it is settled. */
data class Finding(
    val says: String,
    val ref: PageRef? = null,
)

/** Where the difference changed: between the last balance that was right and the first that wasn't. */
data class BreakView(
    val says: String,
    /** Tells this break from the others of the account, whatever is shown of it. */
    val key: Long,
    val from: StatedBalance,
    val to: StatedBalance,
    /** The first of our amounts between the two statements. */
    val rows: List<BreakRow>,
    /** How many come between those and [last], and are read when they are asked for. */
    val between: Int,
    val last: List<BreakRow>,
    val findings: List<Finding>,
    /** A payment of the difference, to be checked and saved. */
    val add: PaymentForm? = null,
)

/** The page of the statement balances of one account in one asset. */
data class BalancePage(
    val title: String,
    val account: Long?,
    /** Until when it agrees, and what differs since. */
    val verdict: List<Verdicts>,
    /** The newest first. */
    val breaks: List<BreakView>,
    /** The newest of the statement balances that agree, as many as were asked for. */
    val agreeing: List<StatedBalance>,
    /** How many agree in all: a file can state a balance in every row. */
    val agreeingCount: Int,
    /** The [agreeing] ones only keep a first difference that nothing accounts for. */
    val unreconciled: Boolean = false,
)

/** How much of a long page of balances has been asked for. */
data class BalanceShown(
    val agreeing: Int = AGREEING_PART,
    /** For a break, by its key, how many more of its payments follow the first ones. */
    val between: Map<Long, Int> = emptyMap(),
)

/** How many of a break's payments are shown at each end, before the rest are asked for. */
const val AT_EACH_END = 10

/** How many more of a break's payments each time they are asked for. */
const val BETWEEN_PART = 100

/** How many statement balances that agree are read at a time. */
const val AGREEING_PART = 50

data class Verdicts(
    val standing: Standing,
    val says: String,
)
