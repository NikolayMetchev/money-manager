package com.moneymanager.presenter.history

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/** Downloads that brought nothing fold across days, up to this many. */
private const val QUIET_DAYS = 31

/** A line with what decides whether it folds. */
internal data class Worded(
    val line: HistoryLine,
    val wording: Wording,
    val date: LocalDate,
    val device: String,
    val undone: Boolean,
)

/**
 * The rows of [lines], newest first: those that follow each other, of one kind, from one device, on one day, are one row
 * with a count. [open] are the changes of the folds that are open.
 */
internal fun folded(
    lines: List<Worded>,
    open: Set<Long>,
): List<HistoryRow> {
    val rows = mutableListOf<HistoryRow>()
    var at = 0
    while (at < lines.size) {
        val first = lines[at]
        var end = at + 1
        while (end < lines.size && together(first, lines[end - 1], lines[end])) end++
        val run = lines.subList(at, end)
        if (run.size == 1) {
            rows += HistoryRow.One(first.line)
        } else {
            val changes = run.map { it.line.change }.toSet()
            val unfolded = changes.any { it in open }
            rows += HistoryRow.Fold(first.line.month, foldTitle(run), foldAbout(run), changes, unfolded)
            if (unfolded) rows += run.map { HistoryRow.One(it.line, inside = true) }
        }
        at = end
    }
    return rows
}

private fun together(
    first: Worded,
    previous: Worded,
    next: Worded,
): Boolean {
    if (first.wording.alike == null || kind(first) != kind(next)) return false
    val quiet = previous.wording.nothingNew && next.wording.nothingNew
    return next.date == first.date || (quiet && next.date.daysUntil(first.date) <= QUIET_DAYS)
}

/** What must be the same for two lines to be one. Null for one that stands alone. */
private fun kind(line: Worded): List<Any?>? = listOf(line.wording.alike, line.device, line.line.month).takeUnless { line.undone }

private fun foldTitle(run: List<Worded>): String {
    val count = run.size
    return when (val alike = run.first().wording.alike) {
        Alike.Answered -> "You answered $count questions"
        is Alike.Downloaded -> "${alike.name} was downloaded, $count times"
        Alike.Changed -> "You made $count changes"
        Alike.Added, null -> "Files were added, $count times"
    }
}

private fun foldAbout(run: List<Worded>): String {
    val first = run.first()
    val day =
        if (run.last().date == first.date) {
            shortDay(first.date)
        } else {
            "${shortDay(run.last().date)} to ${shortDay(first.date)}"
        }
    return listOfNotNull("Nothing new".takeIf { run.all { line -> line.wording.nothingNew } }, day, first.device).joinToString(" · ")
}
