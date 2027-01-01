package com.moneymanager.ui.foundation

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.formatElapsedTime
import com.moneymanager.ui.components.MoneyTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class TaskStripTest {
    @Test
    fun only_a_running_task_says_how_long_it_has_taken_so_far() =
        runComposeUiTest {
            val scope = CoroutineScope(Dispatchers.Default)
            val time = TestTimeSource()
            val manager = TaskManager(scope, timeSource = time)
            val release = CompletableDeferred<Unit>()
            manager.start("download", "Download", "Starting") { "Done" }
            waitUntil { !manager.isRunning("download") }
            manager.start("import", "Adding files", "Reading") { release.await().let { "Done" } }

            setContent { MoneyTheme { TaskStrip(manager) } }

            waitUntilExactlyOneExists(hasText("Elapsed", substring = true))
            onAllNodesWithText("Elapsed", substring = true).assertCountEquals(1)
            onNodeWithText("Took", substring = true).assertIsDisplayed()

            runOnIdle { time += 3.seconds }
            mainClock.advanceTimeBy(1_000)
            waitUntilExactlyOneExists(hasText("Elapsed ${formatElapsedTime(3.seconds)}"))
            release.complete(Unit)
            scope.cancel()
        }

    @Test
    fun the_running_parts_of_a_task_are_shown_under_it() =
        runComposeUiTest {
            val scope = CoroutineScope(Dispatchers.Default)
            val manager = TaskManager(scope)
            val release = CompletableDeferred<Unit>()
            manager.start("all", "Download all", "Downloading 2 folders") {
                startChild("one", "Folder One", "Listing files") { release.await().let { "Done" } }
                startChild("two", "Folder Two", "Listing files") { "Done" }
                "All done"
            }

            setContent { MoneyTheme { TaskStrip(manager) } }

            waitUntilExactlyOneExists(hasText("1 of 2 done", substring = true))
            onNodeWithText("Folder One: Listing files").assertIsDisplayed()
            onNodeWithText("Folder Two", substring = true).assertDoesNotExist()
            release.complete(Unit)
            scope.cancel()
        }

    @Test
    fun what_failed_stays_in_sight_after_the_task_has_finished() =
        runComposeUiTest {
            val scope = CoroutineScope(Dispatchers.Default)
            val manager = TaskManager(scope)
            manager.start("all", "Download all", "Downloading") {
                startChild("one", "Folder One", "Listing files") { error("Unreachable folder") }
                startChild("two", "Folder Two", "Listing files") { "Done" }
                reportIssue("Folder Two: b.csv is unreadable")
                "All done"
            }

            setContent { MoneyTheme { TaskStrip(manager) } }

            waitUntilExactlyOneExists(hasText("Unreachable folder"))
            waitUntilExactlyOneExists(hasText("Download all: All done", substring = true))
            onNodeWithText("Folder One").assertIsDisplayed()
            onNodeWithText("Folder Two: b.csv is unreadable").assertIsDisplayed()
            onNodeWithText("Folder Two").assertDoesNotExist()

            onNodeWithText("Dismiss").performClick()
            onNodeWithText("Download all: All done", substring = true).assertDoesNotExist()
            scope.cancel()
        }

    @Test
    fun an_old_running_task_stays_in_sight_behind_newer_finished_ones() =
        runComposeUiTest {
            val scope = CoroutineScope(Dispatchers.Default)
            val manager = TaskManager(scope)
            val release = CompletableDeferred<Unit>()
            manager.start("long", "Long running", "Working") { release.await().let { "Done" } }
            repeat(3) { index ->
                manager.start("quick-$index", "Quick $index", "Starting") { "Done" }
                waitUntil { !manager.isRunning("quick-$index") }
            }

            setContent { MoneyTheme { TaskStrip(manager) } }

            waitUntilExactlyOneExists(hasText("Long running: Working"))
            onNodeWithText("Quick 0", substring = true).assertDoesNotExist()
            onNodeWithText("Quick 2", substring = true).assertIsDisplayed()
            release.complete(Unit)
            scope.cancel()
        }

    @Test
    fun the_message_that_ends_a_task_leads_to_what_it_saved() =
        runComposeUiTest {
            val scope = CoroutineScope(Dispatchers.Default)
            val manager = TaskManager(scope)
            var seen = 0
            manager.start("saving", "Adding files", "Reading") { "Done" }
            manager.start("nothing", "Looking", "Reading") { "Nothing new" }
            waitUntil { !manager.isRunning("saving") && !manager.isRunning("nothing") }
            val saving =
                manager.tasks.value
                    .single { it.title == "Adding files" }
                    .id

            setContent {
                MoneyTheme {
                    TaskStrip(manager, leadsTo = { task -> PageAction("See what changed") { seen++ }.takeIf { task == saving } })
                }
            }

            onAllNodesWithText("See what changed").assertCountEquals(1)
            onNodeWithText("See what changed").performClick()
            runOnIdle { assertEquals(1, seen) }
            scope.cancel()
        }

    @Test
    fun a_task_can_be_stopped() =
        runComposeUiTest {
            val scope = CoroutineScope(Dispatchers.Default)
            val manager = TaskManager(scope)
            manager.start("long", "Long running", "Working") { CompletableDeferred<Unit>().await().let { "Done" } }

            setContent { MoneyTheme { TaskStrip(manager) } }
            onNodeWithText("Stop").performClick()

            waitUntilExactlyOneExists(hasText("Long running: Cancelled.", substring = true))
            scope.cancel()
        }
}
