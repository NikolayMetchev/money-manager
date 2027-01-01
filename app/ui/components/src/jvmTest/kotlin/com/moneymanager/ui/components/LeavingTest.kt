@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.SaveQueue
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val WAIT = 10_000L
private val DONE: SaveOutcome<String> = SaveOutcome.Saved()

class LeavingTest {
    private class Scene(
        val ui: ComposeUiTest,
        val leaving: Leaving,
        val queue: SaveQueue<String, String>,
        val scope: CoroutineScope,
    ) {
        fun settling() = scope.async { leaving.settle() }

        // Not awaited before it is done: that would hold the thread that draws, which is what completes it.
        fun answerOf(settled: Deferred<Boolean>): Boolean {
            ui.waitUntil(timeoutMillis = WAIT) { settled.isCompleted }
            return runBlocking { settled.await() }
        }

        fun shows(text: String) {
            ui.waitUntil(timeoutMillis = WAIT) {
                ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }

        fun click(text: String) {
            shows(text)
            ui.onNodeWithText(text).performClick()
        }
    }

    private fun scene(test: Scene.() -> Unit) {
        val scope = CoroutineScope(Dispatchers.Default)
        val queues = SaveQueues(scope, TaskManager(scope))
        val leaving = Leaving().apply { this.queues = queues }
        val queue = queues.queue<String, String>()
        runComposeUiTest {
            setContent { MoneyTheme { leaving.Question() } }
            Scene(this, leaving, queue, scope).test()
        }
        scope.cancel()
    }

    @Test
    fun `it goes on at once when nothing is being saved`() =
        scene {
            assertTrue(answerOf(settling()))
        }

    @Test
    fun `it waits for what is being saved`() =
        scene {
            val saving = CompletableDeferred<SaveOutcome<String>>()
            queue.save("a") { saving.await() }
            val settled = settling()
            shows("1 change is still being saved")
            assertFalse(settled.isCompleted)

            saving.complete(DONE)

            assertTrue(answerOf(settled))
        }

    @Test
    fun `waiting can be given up and the save goes on`() =
        scene {
            queue.save("a") { CompletableDeferred<SaveOutcome<String>>().await() }
            val settled = settling()

            click("Go back")

            assertFalse(answerOf(settled))
            assertTrue(queue.state.value.busy)
        }

    @Test
    fun `one that waits for an answer is dropped only when that is said`() =
        scene {
            var confirmed = 0
            queue.save("a") { SaveOutcome.Asks("one payment") { DONE.also { confirmed++ } } }
            val settled = settling()
            shows("waits for your answer")
            assertFalse(settled.isCompleted)

            click("Go on without it")

            assertTrue(answerOf(settled))
            assertEquals(0, confirmed)
        }

    @Test
    fun `one that fails meanwhile is said before it goes on`() =
        scene {
            val saving = CompletableDeferred<SaveOutcome<String>>()
            queue.save("a") { saving.await() }
            val settled = settling()
            shows("still being saved")

            saving.complete(SaveOutcome.Refused("It doesn't add up"))

            shows("It doesn't add up")
            assertFalse(settled.isCompleted)
            click("Go on without it")
            assertTrue(answerOf(settled))
        }

    @Test
    fun `changes that await review are kept by staying and dropped by leaving`() =
        scene {
            leaving.hasPendingReviews = { true }
            val stayed = settling()
            click("Stay")
            assertFalse(answerOf(stayed))

            val left = settling()
            click("Leave and discard")
            assertTrue(answerOf(left))
        }
}
