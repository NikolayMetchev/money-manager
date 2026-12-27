package com.moneymanager.presenter.parts

/**
 * One thing known about what a page shows: whether it agrees, in a sentence, the [reason] if that needs more, and what
 * can be done about it, the thing that puts it right first.
 */
data class VerdictLine(
    val standing: Standing,
    val says: String,
    val reason: String = "",
    val actions: List<PageAction> = emptyList(),
)

private val WORST_FIRST = listOf(Standing.DIFFERS, Standing.UNEXPLAINED, Standing.AGREES, Standing.NOT_CHECKED)

/** The lines of a verdict as they are read: what is wrong first. Lines that are as bad keep their order. */
fun List<VerdictLine>.worstFirst(): List<VerdictLine> = sortedBy { WORST_FIRST.indexOf(it.standing) }
