package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Submits an edit to the background review list. */
typealias QueueEdit = (String, suspend () -> SaveOutcome<Preview>, () -> Unit) -> Unit

/**
 * What a page asks the engine for. A request that changes only what the page shows is saved, and any other says what it
 * would do and waits for a yes. One thing is worked out at a time: [busy] says so, as it can take seconds.
 *
 * [start] runs each piece of that work, under the title it was asked with, and is told how it ended.
 */
class Asking internal constructor(
    private val queue: QueueEdit?,
    private val start: (title: String, doing: String, work: suspend () -> String) -> Unit,
) {
    var busy by mutableStateOf(false)
        private set
    private var pending by mutableStateOf<SaveOutcome.Asks<Preview>?>(null)
    internal val preview: Preview? get() = pending?.preview
    internal var refused by mutableStateOf<String?>(null)
        private set

    /** [onSaved] is called once the request is saved, at once or after the yes. */
    fun ask(
        onSaved: () -> Unit = {},
        title: String = "",
        request: suspend () -> SaveOutcome<Preview>,
    ) {
        if (queue != null) {
            queue.invoke(title, request, onSaved)
        } else {
            work(title, "Working out what changes") {
                asked = title
                settle(request(), onSaved)
            }
        }
    }

    private fun settle(
        outcome: SaveOutcome<Preview>,
        onSaved: () -> Unit,
    ): String =
        when (outcome) {
            is SaveOutcome.Saved -> {
                onSaved()
                "Saved"
            }

            is SaveOutcome.Asks -> {
                saved = onSaved
                pending = outcome
                "Worked out what changes"
            }

            is SaveOutcome.Refused -> {
                refused = outcome.reason
                COULD_NOT
            }
        }

    private var saved: () -> Unit = {}
    private var asked = ""

    internal fun confirm() {
        val confirmed = pending ?: return
        pending = null
        work(asked, "Saving") { settle(confirmed.confirm(), saved) }
    }

    internal fun close() {
        pending = null
        refused = null
    }

    private fun work(
        title: String,
        doing: String,
        block: suspend () -> String,
    ) {
        if (busy) return
        busy = true
        start(title, doing) {
            try {
                block()
            } catch (refusal: IllegalArgumentException) {
                // Such as a write while the database is locked, which says why.
                refused = refusal.message
                COULD_NOT
            } finally {
                busy = false
            }
        }
    }
}

private const val COULD_NOT = "It couldn't be done"

private fun CoroutineScope.start(work: suspend () -> String) {
    launch { val _ = work() }
}

/** Runs a piece of what a page asked for as a task, which goes on when the page is left. Null where there are no tasks. */
val LocalAskingTasks = staticCompositionLocalOf<AskingStart?> { null }

typealias AskingStart = (title: String, doing: String, work: suspend () -> String) -> Unit

/**
 * The [Asking] of the page about [thing], with its dialogs. Its work is a task where there are tasks, and otherwise stops
 * when the page is left.
 */
@Composable
fun rememberAsking(thing: Any?): Asking {
    val scope = rememberCoroutineScope()
    val tasks = LocalAskingTasks.current
    return rememberAsking(thing) { title, doing, work -> tasks?.invoke(title, doing, work) ?: scope.start(work) }
}

/** An [Asking] whose work [start] runs, with its dialogs. */
@Composable
fun rememberAsking(
    thing: Any?,
    queue: QueueEdit? = null,
    start: (title: String, doing: String, work: suspend () -> String) -> Unit,
): Asking {
    val asking = remember(thing, queue) { Asking(queue, start) }
    asking.preview?.let { preview ->
        AskDialog(
            preview.title,
            preview.lines,
            PageAction(preview.title, writes = true) { asking.confirm() },
            PageAction("Cancel") { asking.close() },
        )
    }
    asking.refused?.let { why ->
        AskDialog(
            "It couldn't be done",
            listOf(why),
            PageAction("Close") { asking.close() },
            PageAction("Cancel") { asking.close() },
        )
    }
    return asking
}
