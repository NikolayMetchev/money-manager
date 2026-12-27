package com.moneymanager.presenter.why

/** One change in a history: what caused it, when, and what it altered. */
data class HistoryLine(
    val change: Long,
    /** "You changed it", "bank.csv was added". */
    val title: String,
    val at: String,
    val device: String,
    /** "Description  old -> new", one for each fact it altered. */
    val differences: List<String>,
    /** Null where it can't be undone: [whyNot] says why. */
    val undo: WhyAction.Undo?,
    val whyNot: String,
    /** The payment as it was then: names and values. */
    val whole: List<Pair<String, String>> = emptyList(),
    /** What was copied from a comparison's file, each leading to its place there. */
    val copied: List<Copy> = emptyList(),
)

/** A value that was counted from a comparison's file. */
data class Copy(
    /** "Copied from koinly.csv". */
    val says: String,
    val source: Long,
    val place: SourcePlaceRef,
)

/** What a history is shown as: the latest [SHOWN] changes, and how many there are before them. */
data class History(
    val lines: List<HistoryLine>,
) {
    fun latest(count: Int): List<HistoryLine> = lines.take(count)

    companion object {
        const val SHOWN = 3
    }
}
