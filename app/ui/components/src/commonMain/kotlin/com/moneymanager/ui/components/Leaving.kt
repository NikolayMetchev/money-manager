package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Refusal
import com.moneymanager.presenter.parts.SaveQueues
import kotlinx.coroutines.CompletableDeferred

/**
 * Holds back what would lose a save that isn't done, such as closing the app, until the saves of [queues] are done or a
 * person has said what to drop (docs/v2/design/ui/transactions.md, "Saving"). [Question] has to be shown.
 */
class Leaving {
    /** Those of the database that is open. */
    var queues: SaveQueues? = null

    var hasPendingReviews: () -> Boolean = { false }

    private class Waiting(
        val queues: SaveQueues,
    ) {
        /** What couldn't be saved before is on its page, and isn't lost by leaving now. */
        val before = queues.now().refused
        val reply = CompletableDeferred<Boolean>()
    }

    private var waiting by mutableStateOf<Waiting?>(null)
    private var leavingReviews by mutableStateOf<CompletableDeferred<Boolean>?>(null)

    /** Whether to go on: at once when nothing is being saved. False too while this is already being asked. */
    suspend fun settle(): Boolean {
        if (waiting != null || leavingReviews != null) return false
        if (!settleSaves()) return false
        if (!hasPendingReviews()) return true
        val reply = CompletableDeferred<Boolean>()
        leavingReviews = reply
        return try {
            reply.await()
        } finally {
            leavingReviews = null
        }
    }

    private suspend fun settleSaves(): Boolean {
        val queues = queues?.takeIf { it.now().busy } ?: return true
        val asked = Waiting(queues)
        waiting = asked
        return try {
            asked.reply.await()
        } finally {
            waiting = null
        }
    }

    /** What is shown while [settle] waits. */
    @Composable
    fun Question() {
        leavingReviews?.let { reply ->
            AskDialog(
                "Changes await review",
                listOf("Leaving now discards the changes waiting in To do."),
                PageAction("Leave and discard") { reply.complete(true) },
                PageAction("Stay") { reply.complete(false) },
            )
        }
        val asked = waiting ?: return
        val pending by remember(asked) { asked.queues.changes() }.collectAsState(asked.queues.now())
        var accepted by remember(asked) { mutableStateOf(emptySet<Refusal>()) }
        val failed = pending.refused - asked.before - accepted
        val stay = PageAction("Go back") { asked.reply.complete(false) }
        LaunchedEffect(pending.busy, failed.isEmpty()) {
            if (!pending.busy && failed.isEmpty()) asked.reply.complete(true)
        }
        when {
            failed.isNotEmpty() -> {
                AskDialog(
                    "Not saved",
                    failed.map { "Couldn't save: ${it.reason}" },
                    PageAction("Go on without it") { accepted += failed },
                    stay,
                )
            }

            pending.asking > 0 -> {
                AskDialog(
                    "Not saved yet",
                    listOf(
                        if (pending.asking == 1) {
                            "A change waits for your answer. Going on without answering drops it."
                        } else {
                            "${pending.asking} changes wait for your answer. Going on without answering drops them."
                        },
                    ),
                    PageAction("Go on without it") { asked.queues.dropAsking() },
                    stay,
                )
            }

            pending.busy -> {
                AppDialog("Still saving", onDismiss = stay.run, buttons = { TextAction(stay) }) {
                    val saving = if (pending.saving == 1) "1 change is" else "${pending.saving} changes are"
                    Loading(what = "$saving still being saved")
                }
            }
        }
    }
}
