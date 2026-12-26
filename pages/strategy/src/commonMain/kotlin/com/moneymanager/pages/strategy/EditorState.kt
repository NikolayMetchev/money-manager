package com.moneymanager.pages.strategy

import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.strategy.Problem
import com.moneymanager.core.strategy.ReadingDifference
import com.moneymanager.core.strategy.Strategy

/** Which rows of the sample are listed. */
enum class RowFilter { ALL, LEFT_OUT, UNREADABLE, CHANGED }

/** How the draft's reading differs from the saved strategy's. */
data class ChangesView(
    val differences: List<ReadingDifference>,
) {
    val rows: Set<SourceRow> = differences.flatMap { it.rows }.toSet()

    val summary: String? =
        differences
            .takeIf { it.isNotEmpty() }
            ?.let { "Since saved: " + count(rows.size, "row") + (if (rows.size == 1) " changes" else " change") }
}

/** What an editor shows. */
data class EditorState(
    val name: String,
    /** False until the strategy was looked for. */
    val loaded: Boolean = false,
    /** Null if there is no such strategy. */
    val draft: Strategy? = null,
    val saved: Strategy? = null,
    val builtIn: Boolean = false,
    /** It was proposed for a file and was never saved. */
    val new: Boolean = false,
    val samples: List<SampleChoice> = emptyList(),
    /** The name of the file it is tried on. */
    val sample: String? = null,
    val reading: ReadingView? = null,
    /** How many rows are done, while the sample is being read. */
    val readingRows: Int? = null,
    /** Why the sample couldn't be tried. */
    val sampleProblem: String? = null,
    /** Whether the draft fits the sample. Null without a sample. */
    val fits: Boolean? = null,
    /** The other strategies that fit the sample too. */
    val otherFits: List<String> = emptyList(),
    val changes: ChangesView? = null,
    val problems: List<Problem> = emptyList(),
    /** The strategy's file, while it is edited as text. */
    val text: String? = null,
    val textProblems: List<Problem> = emptyList(),
    val filter: RowFilter = RowFilter.ALL,
    val row: SourceRow? = null,
    val list: RuleList = RuleList.Records,
    /** The rule that is chosen in [list], counted from 0. */
    val rule: Int? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** What just happened, such as "Saved". */
    val notice: String? = null,
) {
    val changed: Boolean get() = draft != saved

    /** What stands in the way of saving. */
    val toFix: Int get() = if (text != null && textProblems.isNotEmpty()) textProblems.size else problems.size

    val canSave: Boolean get() = draft != null && toFix == 0 && changed

    val saveLabel: String get() = if (toFix == 0) "Save" else "Save (${count(toFix, "thing")} to fix)"

    /** The rows and records are those of the last version that could be tried. */
    val stale: Boolean get() = reading != null && toFix > 0

    val rows: List<RowView>
        get() =
            reading?.rows.orEmpty().filter { row ->
                when (filter) {
                    RowFilter.ALL -> true
                    RowFilter.LEFT_OUT -> row.standing == RowStanding.LEFT_OUT
                    RowFilter.UNREADABLE -> row.standing == RowStanding.UNREADABLE
                    RowFilter.CHANGED -> row.row in changes?.rows.orEmpty()
                }
            }

    val chosenRow: SourceRow? get() = row?.takeIf { chosen -> rows.any { it.row == chosen } } ?: rows.firstOrNull()?.row
}
