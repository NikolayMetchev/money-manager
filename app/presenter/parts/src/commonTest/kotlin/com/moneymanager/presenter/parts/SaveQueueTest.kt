package com.moneymanager.presenter.parts

import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val SAVED: SaveOutcome<String> = SaveOutcome.Saved()

class SaveQueueTest {
    private fun TestScope.queue() = SaveQueues(backgroundScope, TaskManager(backgroundScope)).queue<String, String>()

    @Test
    fun saves_are_done_one_after_another() =
        runTest {
            val queue = queue()
            val first = CompletableDeferred<SaveOutcome<String>>()
            val done = mutableListOf<String>()
            queue.save("a") { first.await().also { done += "a" } }
            queue.save("b") { SAVED.also { done += "b" } }
            testScheduler.runCurrent()

            assertEquals(listOf("a", "b"), queue.state.value.saving)
            assertTrue(queue.state.value.busy)
            assertEquals(emptyList(), done)

            first.complete(SAVED)
            testScheduler.runCurrent()

            assertEquals(listOf("a", "b"), done)
            assertFalse(queue.state.value.busy)
        }

    @Test
    fun one_that_changes_more_waits_for_the_answer() =
        runTest {
            val queue = queue()
            var confirmed = 0
            val asks = SaveOutcome.Asks("one payment") { SAVED.also { confirmed++ } }
            queue.save("a") { asks }
            queue.save("b") { asks }
            testScheduler.runCurrent()

            assertEquals(Saves.Asking("a", "one payment"), queue.state.value.asking)
            queue.answer(false)
            testScheduler.runCurrent()
            assertEquals(0, confirmed)
            assertNull(queue.state.value.saved)

            assertEquals(
                "b",
                queue.state.value.asking
                    ?.key,
            )
            queue.answer(true)
            testScheduler.runCurrent()
            assertEquals(1, confirmed)
            assertEquals(
                "b",
                queue.state.value.saved
                    ?.key,
            )
            assertFalse(queue.state.value.busy)
        }

    @Test
    fun one_that_fails_says_why_and_the_next_is_still_saved() =
        runTest {
            val queue = queue()
            queue.save("a") { error("It doesn't add up") }
            queue.save("b") { SAVED }
            testScheduler.runCurrent()

            assertEquals(mapOf("a" to "It doesn't add up"), queue.state.value.refused)
            assertEquals(
                "b",
                queue.state.value.saved
                    ?.key,
            )

            queue.reopened("a")
            assertEquals(emptyMap(), queue.state.value.refused)
        }

    @Test
    fun what_was_saved_can_be_undone_once() =
        runTest {
            val queue = queue()
            var undone = 0
            queue.save("a") { SaveOutcome.Saved { SAVED.also { undone++ } } }
            testScheduler.runCurrent()

            queue.undo()
            queue.undo()
            testScheduler.runCurrent()

            assertEquals(1, undone)
            assertNull(
                queue.state.value.saved
                    ?.undo,
            )
        }
}
