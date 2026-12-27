package com.moneymanager.presenter.todo

import com.moneymanager.importengineapi.QuestionRef
import com.moneymanager.presenter.parts.SaveQueues

/** What was typed into the form of a gap: the amounts by record, and what was chosen. */
data class GapDraft(
    val amounts: Map<Long, String>,
    val account: Pick?,
    val asset: Pick?,
)

/**
 * The answers that nobody waits for (docs/v2/design/ui/todo.md, "What can be done"): the next question is there at once,
 * the answers are saved one after another in one of [queues], and one that can't be saved comes back with what was typed.
 */
class ToDoSaves(
    private val pages: ToDoPages,
    queues: SaveQueues,
) {
    val queue = queues.queue<QuestionRef, List<String>>()

    /** By question, what was typed and not yet saved. */
    private val drafts = mutableMapOf<QuestionRef, GapDraft>()

    /** What was typed, or null if nothing was, so the form starts afresh. */
    fun draft(ref: QuestionRef): GapDraft? = drafts[ref]

    fun keep(
        ref: QuestionRef,
        draft: GapDraft,
    ) {
        drafts[ref] = draft
    }

    fun save(
        ref: QuestionRef,
        answer: Answer,
        shown: Collection<Long?>,
    ) {
        queue.save(ref) { pages.saveLater(answer, shown) }
    }
}
