package com.moneymanager.presenter.parts

import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

/** A save of one of the queues that couldn't be done. */
data class Refusal(
    val queue: Int,
    val key: Any?,
    val reason: String,
)

/** What the saves of every queue still have to do. */
data class Pending(
    /** Those that are being saved or wait their turn, those in [asking] with them. */
    val saving: Int = 0,
    /** Those that nothing happens to until they are answered. */
    val asking: Int = 0,
    val refused: Set<Refusal> = emptySet(),
) {
    val busy: Boolean get() = saving > 0
}

/**
 * Every [SaveQueue] of one open database, as closing it or replacing its file would lose what they haven't saved. A
 * queue can only be had from here, so none is forgotten. [scope] ends them.
 */
class SaveQueues(
    private val scope: CoroutineScope,
    private val tasks: TaskManager,
) {
    private val queues = MutableStateFlow(emptyList<SaveQueue<*, *>>())

    fun <K : Any, P> queue(): SaveQueue<K, P> {
        val queue = SaveQueue<K, P>(scope, tasks, "save-${queues.value.size}")
        queues.update { it + queue }
        return queue
    }

    fun now(): Pending = pending(queues.value.map { it.state.value })

    /** [now], again whenever a queue changes. Queues made after this is called aren't heard. */
    fun changes(): Flow<Pending> {
        val states = queues.value.map { it.state }
        return if (states.isEmpty()) flowOf(Pending()) else combine(states) { pending(it.asList()) }
    }

    /** Drops every save that waits for an answer. */
    fun dropAsking() {
        queues.value.filter { it.state.value.asking != null }.forEach { it.answer(false) }
    }

    private fun pending(states: List<Saves<*, *>>): Pending =
        Pending(
            states.sumOf { it.saving.size },
            states.count { it.asking != null },
            states.flatMapIndexedTo(mutableSetOf()) { index, saves ->
                saves.refused.map { [key, reason] -> Refusal(index, key, reason) }
            },
        )
}
