package com.moneymanager.pages.history

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.queries.ChangeFacts
import com.moneymanager.core.queries.ChangedSourceKind
import com.moneymanager.core.queries.SourceAct
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.sources.ReportKind
import com.moneymanager.pages.sources.ReportRow
import com.moneymanager.pages.sources.ReportSection
import com.moneymanager.pages.sources.ReportView
import com.moneymanager.pages.sources.reportContext
import com.moneymanager.pages.sources.reportView

/** Where undoing has got: a report of what it will do or did, or why it can't. */
class UndoStep(
    val view: ReportView? = null,
    val refused: String = "",
    /** Saves what [view] shows. */
    val save: (suspend () -> UndoStep)? = null,
)

/** The report of an undo, which is that of any request with what is left as it is. */
internal suspend fun undoReport(
    facts: ChangeFacts,
    title: String,
    left: List<String>,
    report: ImportReport,
    saved: Boolean,
    database: MoneyManagerDatabase,
    confirm: () -> Unit,
    dismiss: () -> Unit,
): ReportView {
    val notFetched =
        facts.sources.filter { it.kind == ChangedSourceKind.DOWNLOAD && it.act == SourceAct.ADDED }
    val extra =
        listOfNotNull(
            ReportSection(
                "left",
                "Changed again since, and left as they are",
                left.map { ReportRow(it) },
                standsOut = true,
            ).takeIf { left.isNotEmpty() },
            ReportSection(
                "download",
                "What is undone isn't downloaded again",
                notFetched.map { ReportRow(it.name, about = "Restoring it brings it back") },
                standsOut = true,
            ).takeIf { notFetched.isNotEmpty() },
        )
    val view =
        reportView(
            ReportKind.UNDOING,
            report,
            saved,
            context = reportContext(database),
            extra = extra,
            confirm = if (saved) null else PageAction(ReportKind.UNDOING.confirm, writes = true) { confirm() },
            dismiss = PageAction(if (saved) "Close" else "Cancel") { dismiss() },
        )
    val gone = report.transactionsRemoved.size.toLong()
    // An undo reads no rows, so what a report says of rows doesn't apply to it.
    val verdict =
        when (gone) {
            0L -> "Nothing disappears."
            1L -> "1 payment disappears."
            else -> "${payments(gone)} disappear."
        }
    return view.copy(subtitle = "$title, ${dayText(localTime(facts.happenedAt).date.toString())}", verdict = verdict, needs = gone > 0)
}
