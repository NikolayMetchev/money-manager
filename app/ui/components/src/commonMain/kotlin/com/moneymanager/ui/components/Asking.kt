package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What a page asks the engine for. A request that changes only what the page shows is saved, and any other says what it
 * would do and waits for a yes. One thing is worked out at a time: [busy] says so, as it can take seconds.
 */
class Asking internal constructor(
    private val scope: CoroutineScope,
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
        request: suspend () -> SaveOutcome<Preview>,
    ) = work {
        settle(request(), onSaved)
    }

    private fun settle(
        outcome: SaveOutcome<Preview>,
        onSaved: () -> Unit,
    ) {
        when (outcome) {
            is SaveOutcome.Saved -> {
                onSaved()
            }

            is SaveOutcome.Asks -> {
                saved = onSaved
                pending = outcome
            }

            is SaveOutcome.Refused -> {
                refused = outcome.reason
            }
        }
    }

    private var saved: () -> Unit = {}

    internal fun confirm() {
        val confirmed = pending ?: return
        pending = null
        work { settle(confirmed.confirm(), saved) }
    }

    internal fun close() {
        pending = null
        refused = null
    }

    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (refusal: IllegalArgumentException) {
                // Such as a write while the database is locked, which says why.
                refused = refusal.message
            } finally {
                busy = false
            }
        }
    }
}

/** The [Asking] of the page about [thing], with its dialogs. */
@Composable
fun rememberAsking(thing: Any?): Asking {
    val scope = rememberCoroutineScope()
    val asking = remember(thing) { Asking(scope) }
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
