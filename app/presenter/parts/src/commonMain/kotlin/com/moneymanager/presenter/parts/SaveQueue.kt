package com.moneymanager.presenter.parts

import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How one save ended, or what it waits for. [P] is what a page shows of a change before it is agreed to. */
sealed interface SaveOutcome<out P> {
    /** It is saved. [undo] takes it back, where it can be. */
    data class Saved<P>(
        val undo: (suspend () -> SaveOutcome<P>)? = null,
    ) : SaveOutcome<P>

    /** It changes more than the person knows about, so nothing is saved until [confirm] is agreed to. */
    data class Asks<P>(
        val preview: P,
        val confirm: suspend () -> SaveOutcome<P>,
    ) : SaveOutcome<P>

    /** It can't be done: the form opens again, and says why. */
    data class Refused(
        val reason: String,
    ) : SaveOutcome<Nothing>
}

/** What is being saved, and what came of it. */
data class Saves<K, P>(
    /** What is saved now and what waits its turn, in that order. Each row of these says "Saving". */
    val saving: List<K> = emptyList(),
    /** The one that waits for an answer. */
    val asking: Asking<K, P>? = null,
    /** Those that couldn't be done, until their form has been opened again. */
    val refused: Map<K, String> = emptyMap(),
    /** The one saved last. */
    val saved: Done<K, P>? = null,
) {
    /** Leaving the app now would lose something, so it waits or asks first. See [SaveQueues]. */
    val busy: Boolean get() = saving.isNotEmpty()

    data class Asking<K, P>(
        val key: K,
        val preview: P,
    )

    data class Done<K, P>(
        val key: K,
        val undo: (suspend () -> SaveOutcome<P>)?,
    )
}

/**
 * Saves that nobody waits for (docs/v2/design/ui/transactions.md, "Saving"). The form closes, the saves are done one
 * after another, each on top of the one before, and [state] says which are still going. [scope] ends them.
 */
class SaveQueue<K : Any, P> internal constructor(
    scope: CoroutineScope,
    private val tasks: TaskManager,
    /** Tells the tasks of this queue from those of another. */
    private val name: String,
) {
    private class Job<K, P>(
        val key: K,
        val work: suspend () -> SaveOutcome<P>,
    )

    private val jobs = Channel<Job<K, P>>(Channel.UNLIMITED)
    private val saves = MutableStateFlow(Saves<K, P>())
    private var answer: CompletableDeferred<Boolean>? = null
    private var taken = 0

    val state: StateFlow<Saves<K, P>> = saves.asStateFlow()

    init {
        scope.launch {
            for (job in jobs) run(job)
        }
    }

    fun save(
        key: K,
        work: suspend () -> SaveOutcome<P>,
    ) {
        saves.update { it.copy(saving = it.saving + key, refused = it.refused - key) }
        jobs.trySend(Job(key, work))
    }

    /** The answer to [Saves.asking]: whether it is saved as shown. */
    fun answer(save: Boolean) {
        answer?.complete(save)
    }

    fun undo() {
        val done = saves.value.saved ?: return
        val undo = done.undo ?: return
        saves.update { it.copy(saved = null) }
        save(done.key, undo)
    }

    /** The form of [key] is open again, with the reason. */
    fun reopened(key: K) {
        saves.update { it.copy(refused = it.refused - key) }
    }

    private suspend fun run(job: Job<K, P>) {
        var work = job.work
        var going = true
        while (going) {
            going = false
            when (val outcome = asTask(work)) {
                is SaveOutcome.Saved -> {
                    saves.update { it.copy(saved = Saves.Done(job.key, outcome.undo)) }
                }

                is SaveOutcome.Refused -> {
                    saves.update { it.copy(refused = it.refused + (job.key to outcome.reason)) }
                }

                is SaveOutcome.Asks -> {
                    val reply = CompletableDeferred<Boolean>()
                    answer = reply
                    saves.update { it.copy(asking = Saves.Asking(job.key, outcome.preview)) }
                    going = reply.await()
                    work = outcome.confirm
                    answer = null
                    saves.update { it.copy(asking = null) }
                }
            }
        }
        saves.update { it.copy(saving = it.saving - job.key) }
    }

    /** Each save shows as a background task, with what it is doing while it runs. */
    private suspend fun asTask(work: suspend () -> SaveOutcome<P>): SaveOutcome<P> =
        tasks.run(
            key = "$name-${taken++}",
            title = "Saving a change",
            initialDetail = "Saving",
            finalDetail = { outcome: SaveOutcome<P> ->
                when (outcome) {
                    is SaveOutcome.Saved -> "Saved."
                    is SaveOutcome.Asks -> "Waiting for your answer."
                    is SaveOutcome.Refused -> "Not saved: ${outcome.reason}"
                }
            },
        ) { attempt(work) }

    // A save that throws mustn't end the queue: the ones after it would say "Saving" for ever.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun attempt(work: suspend () -> SaveOutcome<P>): SaveOutcome<P> =
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            SaveOutcome.Refused(failure.message ?: "It couldn't be saved")
        }
}
