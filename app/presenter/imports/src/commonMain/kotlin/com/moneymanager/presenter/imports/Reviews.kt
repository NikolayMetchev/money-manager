package com.moneymanager.presenter.imports

import com.moneymanager.database.Ledger
import com.moneymanager.importdirectory.Change
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SAVE_STALE
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.saveRefusal
import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/** Background edits stay in To do until applied or explicitly discarded. */
class Reviews internal constructor(
    private val ledger: Ledger,
    private val tasks: TaskManager,
) {
    private val next = MutableStateFlow(0L)
    private val mutableEntries = MutableStateFlow<Map<ReviewRef, ReviewEntry>>(emptyMap())
    val entries = mutableEntries.asStateFlow()

    internal fun prepare(
        title: String,
        make: suspend () -> Change,
    ) = enqueue(title) { ref, entry ->
        show(ref, entry, make(), make)
        "Review in To do"
    }

    /** Queues a background edit whose preview is already described in words. */
    fun prepareEdit(
        title: String,
        request: suspend () -> SaveOutcome<Preview>,
        onSaved: () -> Unit,
    ) {
        enqueue(title) { ref, entry -> showEdit(ref, entry, request(), request, onSaved) }
    }

    private suspend fun showEdit(
        ref: ReviewRef,
        entry: ReviewEntry,
        outcome: SaveOutcome<Preview>,
        request: suspend () -> SaveOutcome<Preview>,
        onSaved: () -> Unit,
        refreshed: Boolean = false,
    ): String =
        when (outcome) {
            is SaveOutcome.Saved -> {
                val done =
                    ReportView(
                        ReportKind.EDITING.after,
                        entry.title,
                        "The changes were applied.",
                        needs = false,
                        dismiss = PageAction("Close") { discard(ref) },
                    )
                update(ref, RunState.Shown(done), applied = true)
                onSaved()
                "Saved"
            }

            is SaveOutcome.Asks -> {
                val preview = outcome.preview
                val view =
                    ReportView(
                        ReportKind.EDITING.before,
                        entry.title,
                        if (refreshed) "The ledger changed. This report was updated." else "Ready to apply.",
                        needs = false,
                        sections = listOf(ReportSection("edit", "What changes", preview.lines.map { ReportRow(it) }, standsOut = true)),
                        confirm =
                            PageAction(ReportKind.EDITING.confirm, writes = true) {
                                val current = entries.value[ref] ?: return@PageAction
                                work(ref, current, "Applying changes") {
                                    val result = outcome.confirm()
                                    if (result is SaveOutcome.Refused && result.reason == SAVE_STALE) {
                                        showEdit(ref, entry, request(), request, onSaved, refreshed = true)
                                    } else {
                                        showEdit(ref, entry, result, request, onSaved)
                                    }
                                }
                            },
                        dismiss = PageAction("Discard") { discard(ref) },
                    )
                update(ref, RunState.Shown(view))
                "Review in To do"
            }

            is SaveOutcome.Refused -> {
                update(ref, RunState.Message(outcome.reason, failed = true))
                outcome.reason
            }
        }

    private fun enqueue(
        title: String,
        prepare: suspend (ReviewRef, ReviewEntry) -> String,
    ): ReviewRef {
        val ref = ReviewRef(next.getAndUpdate { it + 1 })
        val initial =
            ReviewEntry(
                title,
                RunState.Idle,
                retry =
                    PageAction("Prepare again") {
                        val current = entries.value[ref] ?: return@PageAction
                        work(ref, current, "Working out what changes") { prepare(ref, current) }
                    },
            )
        mutableEntries.update { it + (ref to initial) }
        work(ref, initial, "Working out what changes") { prepare(ref, initial) }
        return ref
    }

    private suspend fun show(
        ref: ReviewRef,
        entry: ReviewEntry,
        change: Change,
        make: suspend () -> Change,
        refreshed: Boolean = false,
    ) {
        if (change.report.status == RequestStatus.REFUSED || change.report.status == RequestStatus.STALE) {
            update(ref, RunState.Message(change.report.saveRefusal(), failed = true))
            return
        }
        if (change.report.status == RequestStatus.SAVED) {
            update(ref, RunState.Message("Nothing needs applying"))
            return
        }
        val kind = ReportKind.EDITING
        val confirm =
            PageAction(kind.confirm, writes = true) {
                val current = entries.value[ref] ?: return@PageAction
                work(ref, current, "Applying changes") {
                    val done = view(ref, entry.title, change, applied = true)
                    val report = change.confirm()
                    when (report.status) {
                        RequestStatus.SAVED -> {
                            update(ref, RunState.Shown(done), applied = true)
                            "Changes applied"
                        }

                        RequestStatus.STALE -> {
                            show(ref, entry, make(), make, refreshed = true)
                            "Review updated in To do"
                        }

                        else -> {
                            error(report.problems.joinToString(" ").ifEmpty { "Nothing was saved" })
                        }
                    }
                }
            }
        val view = view(ref, entry.title, change, applied = false, confirm = confirm)
        val shown = if (refreshed) view.copy(verdict = "The ledger changed. This report was updated. ${view.verdict}") else view
        update(ref, RunState.Shown(shown))
    }

    private suspend fun view(
        ref: ReviewRef,
        title: String,
        change: Change,
        applied: Boolean,
        confirm: PageAction? = null,
    ): ReportView =
        reportView(
            ReportKind.EDITING,
            change.report,
            saved = applied,
            context = reportContext(ledger.database),
            confirm = confirm,
            dismiss = PageAction(if (applied) "Close" else "Discard") { discard(ref) },
        ).copy(subtitle = title)

    private fun work(
        ref: ReviewRef,
        entry: ReviewEntry,
        doing: String,
        block: suspend () -> String,
    ) {
        val key = "review ${ref.id} ${next.getAndUpdate { it + 1 }}"
        val stop =
            PageAction("Stop") {
                tasks.tasks.value
                    .firstOrNull { it.key == key && it.isRunning }
                    ?.let { tasks.cancel(it.id) }
            }
        val working = entry.copy(state = RunState.Working(doing, stop))
        val claimed =
            mutableEntries.updateAndGet { all ->
                if (all[ref] === entry && entry.state !is RunState.Working && !entry.applied) all + (ref to working) else all
            }
        if (claimed[ref] !== working) return
        val onCancelled = {
            val retry =
                if (entry.state is RunState.Idle) {
                    entry.copy(state = RunState.Message("Preparation was stopped", failed = true))
                } else {
                    entry
                }
            mutableEntries.update { all -> if (all[ref] === working) all + (ref to retry) else all }
        }
        tasks.start(key, entry.title, doing, onCancelled = onCancelled) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                update(ref, RunState.Message(expected.message ?: expected.toString(), failed = true))
                throw expected
            }
        }
    }

    fun discard(ref: ReviewRef) {
        mutableEntries.update { all -> if (all[ref]?.state is RunState.Working) all else all - ref }
    }

    private fun update(
        ref: ReviewRef,
        state: RunState,
        applied: Boolean = false,
    ) {
        mutableEntries.update { all ->
            val entry = all[ref] ?: return@update all
            all + (ref to entry.copy(state = state, applied = applied, retry = entry.retry.takeUnless { applied }))
        }
    }
}

data class ReviewEntry(
    val title: String,
    val state: RunState,
    val applied: Boolean = false,
    val retry: PageAction?,
)
