package com.moneymanager.presenter.parts

import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private val DONE: SaveOutcome<String> = SaveOutcome.Saved()

class SaveQueuesTest {
    @Test
    fun what_every_queue_has_left_is_counted() =
        runTest {
            val queues = SaveQueues(backgroundScope, TaskManager(backgroundScope))
            val first = queues.queue<String, String>()
            val second = queues.queue<Int, String>()
            val saving = CompletableDeferred<SaveOutcome<String>>()
            var confirmed = 0

            first.save("a") { saving.await() }
            second.save(1) { SaveOutcome.Asks("one payment") { DONE.also { confirmed++ } } }
            testScheduler.runCurrent()
            assertEquals(Pending(saving = 2, asking = 1), queues.changes().first())

            queues.dropAsking()
            saving.complete(SaveOutcome.Refused("It doesn't add up"))
            testScheduler.runCurrent()

            assertEquals(Pending(refused = setOf(Refusal(0, "a", "It doesn't add up"))), queues.now())
            assertEquals(0, confirmed)
        }

    @Test
    fun without_a_queue_nothing_is_left() =
        runTest {
            assertEquals(Pending(), SaveQueues(backgroundScope, TaskManager(backgroundScope)).changes().first())
        }
}
