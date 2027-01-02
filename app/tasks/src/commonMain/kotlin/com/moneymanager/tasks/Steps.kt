package com.moneymanager.tasks

import co.touchlab.kermit.Logger
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Where [step] and [stepOf] show what is being done. It travels in the coroutine context, so that code deep inside a long
 * run can say where it is without being handed anything. [TaskManager] puts one in every task it runs.
 */
class Steps(
    private val show: (Progress) -> Unit,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<Steps>

    private var counting: String? = null
    private var shown = TimeSource.Monotonic.markNow()
    private var logged = TimeSource.Monotonic.markNow()

    internal fun started(what: String) {
        counting = null
        show(Progress(what))
    }

    internal fun at(progress: Progress) {
        counting = null
        show(progress)
    }

    /** Shown and logged only now and then, as a loop may pass here thousands of times a second. */
    internal fun counted(
        what: String,
        done: Int,
        total: Int,
    ) {
        val first = counting != what
        if (first) {
            counting = what
            logged = TimeSource.Monotonic.markNow()
        }
        if (!first && done + 1 < total && shown.elapsedNow() < SHOW_EVERY) return
        shown = TimeSource.Monotonic.markNow()
        val detail = "$what: ${done + 1} of $total"
        if (logged.elapsedNow() >= LOG_EVERY) {
            logged = TimeSource.Monotonic.markNow()
            stepLogger.i { detail }
        }
        show(Progress.counted(detail, done, total))
    }

    internal fun inside(
        what: String,
        progress: Progress,
    ) = show(progress.copy(detail = "$what · ${progress.detail}"))
}

private val stepLogger = Logger.withTag("Step")

private val SHOW_EVERY = 100.milliseconds
private val LOG_EVERY = 5.seconds

/**
 * Says that [what] is being done, and logs how long it took. A cancelled run stops here: database reads don't look for
 * cancellation, so without this it would go on to the next long step.
 */
suspend fun <T> step(
    what: String,
    block: suspend () -> T,
): T {
    currentCoroutineContext().ensureActive()
    stepLogger.i { "$what…" }
    currentCoroutineContext()[Steps]?.started(what)
    val start = TimeSource.Monotonic.markNow()
    var finished = false
    try {
        return block().also { finished = true }
    } finally {
        stepLogger.i { "$what: ${if (finished) "done" else "stopped"} after ${start.elapsedNow()}" }
    }
}

/** Shows [what] is being done, for a caller that logs it itself. */
suspend fun saying(what: String) {
    currentCoroutineContext().saying(what)
}

/** Shows how far something has got, for a caller that counts it itself. */
suspend fun saying(progress: Progress) {
    currentCoroutineContext()[Steps]?.at(progress)
}

/** Reports progress from synchronous work running with this coroutine context. */
fun CoroutineContext.saying(what: String) {
    this[Steps]?.started(what)
}

/** Says that item [index] (from 0) of [total] of [what] is being worked on, unless the run is cancelled. */
suspend fun stepOf(
    what: String,
    index: Int,
    total: Int,
) {
    val context = currentCoroutineContext()
    context.ensureActive()
    context[Steps]?.counted(what, index, total)
}

/** [block] as one part of [what]: the steps inside it are shown after it, so that neither hides the other. */
suspend fun <T> within(
    what: String,
    block: suspend () -> T,
): T {
    val outer = currentCoroutineContext()[Steps] ?: return block()
    return withContext(Steps { outer.inside(what, it) }) { block() }
}
