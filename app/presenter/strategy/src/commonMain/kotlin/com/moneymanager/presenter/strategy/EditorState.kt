package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.DatabaseTable
import com.moneymanager.csvimporter.Problem
import com.moneymanager.csvimporter.ReadingDifference
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.presenter.parts.counted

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
    /** What a person is told of how a first draft was made, until it is put away. */
    val notes: List<String> = emptyList(),
    /** The name of the file it is tried on. */
    val sample: String? = null,
    val reading: ReadingView? = null,
    /** The draft that [reading] was made with. */
    val readOf: Strategy? = null,
    /** How many rows are done, while the sample is being read. */
    val readingRows: Int? = null,
    /** How many rows there are to read, once that is known. */
    val readingOf: Int? = null,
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
    /** For an API, the request whose items and rules are shown. */
    val request: Int = 0,
    /** For an API, the connections that use it. */
    val connections: List<ConnectionChoice> = emptyList(),
    /** A try of the server, while its panel is open. */
    val trying: TryState? = null,
    /** A draft that this device kept and that wasn't saved, to be used or thrown away. */
    val kept: Strategy? = null,
    /** It was saved by someone else since it was opened, and the person has to say which stays. */
    val elsewhere: Elsewhere? = null,
    val allFiles: AllFilesView? = null,
    /** The report of adding the sample as the draft reads it. */
    val wouldAdd: ImportReport? = null,
    /** That report is being made. */
    val workingOut: Boolean = false,
    /** The files that were read with it, offered to be read again after a save. */
    val readAgain: List<SampleChoice> = emptyList(),
    /** This database holds its own copy, which can be renamed. */
    val ownCopy: Boolean = false,
    /** It is a built-in strategy that was changed here. */
    val changedBuiltIn: Boolean = false,
    /** What adding the sample would do can be shown. */
    val addable: Boolean = false,
    /** The sample is a file that says no account, so one can be typed to try it with. */
    val asksAccount: Boolean = false,
    /** The account that was typed to try the sample with. */
    val account: String = "",
    /** The tables of a SQLite sample. */
    val tables: List<DatabaseTable> = emptyList(),
    /** For each table of `rowsFrom`, how many rows name no row of it. */
    val unnamed: Map<String, Int> = emptyMap(),
) {
    val changed: Boolean get() = draft != saved

    /** What stands in the way of saving. */
    val toFix: Int get() = if (text != null && textProblems.isNotEmpty()) textProblems.size else problems.size

    val canSave: Boolean get() = draft != null && toFix == 0 && changed

    val saveLabel: String get() = if (toFix == 0) "Save" else "Save (${count(toFix, "thing")} to fix)"

    /** How far the reading is, such as "Reading… 12,000 of 50,000 rows". */
    val readingSays: String?
        get() =
            readingRows?.let { done ->
                "Reading… " + (readingOf?.let { "${counted(done)} of ${counted(it)} rows" } ?: "${counted(done)} rows")
            }

    /** The rows and records are those of the last version that could be tried. */
    val stale: Boolean get() = reading != null && toFix > 0 && readOf != draft

    /** The list of rules whose sample is shown: a file's records, or the chosen request's. */
    val records: RuleList get() = if (draft?.api != null) RuleList.Request(request) else RuleList.Records

    /** The sample as it is listed: all of a file, or the items of the chosen request. */
    val shown: ReadingView? by lazy {
        val whole = reading
        if (draft?.api == null) whole else draft.requests.getOrNull(request)?.let { whole?.ofRequest(it.name) }
    }

    val rows: List<RowView>
        get() =
            shown?.rows.orEmpty().filter { row ->
                when (filter) {
                    RowFilter.ALL -> true
                    RowFilter.LEFT_OUT -> row.standing == RowStanding.LEFT_OUT
                    RowFilter.UNREADABLE -> row.standing == RowStanding.UNREADABLE
                    RowFilter.CHANGED -> row.row in changes?.rows.orEmpty()
                }
            }

    val chosenRow: SourceRow? get() = row?.takeIf { chosen -> rows.any { it.row == chosen } } ?: rows.firstOrNull()?.row
}

/**
 * Whether the sample is read again for [draft]. With things to fix, what was read stays, unless what makes the rows
 * (the query or the text rules) has changed and has nothing to fix: a new strategy's rules are made from its rows.
 */
internal fun EditorState.rowsToRead(draft: Strategy): Boolean {
    if (reading == null || problems.isEmpty()) return true
    val before = readOf ?: return false
    val changed = before.query != draft.query || before.text != draft.text
    return changed && problems.none { it.path.startsWith("query") || it.path.startsWith("text") }
}
