package com.moneymanager.ui.foundation

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskStatus
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.TextAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

class BackgroundAskingTest {
    @Test
    fun what_is_asked_goes_on_after_the_page_is_left_and_asks_wherever_one_is() =
        runComposeUiTest {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val tasks = TaskManager(scope)
            val workedOut = CompletableDeferred<Unit>()
            var saved = false
            val page =
                object : Screens {
                    override fun list(place: Place): PaneContent? =
                        if (place != Place.ACCOUNTS) {
                            null
                        } else {
                            {
                                val asking = LocalBackgroundAsking.current
                                PageColumn {
                                    TextAction(
                                        PageAction("Ask") {
                                            asking?.ask(title = "Merge the two") {
                                                workedOut.await()
                                                SaveOutcome.Asks(Preview("Merge", listOf("One payment will change"))) {
                                                    saved = true
                                                    SaveOutcome.Saved()
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                }
            setContent { AppFrame(listOf(page), Place.ACCOUNTS, tasks = tasks) }

            onNodeWithText("Ask").performClick()
            onNodeWithText(Place.FIRST.title).performClick()
            workedOut.complete(Unit)
            waitUntil { tasks.tasks.value.any { it.status == TaskStatus.SUCCEEDED } }
            onNodeWithText("One payment will change").assertExists()

            onNode(hasText("Merge") and hasClickAction()).performClick()
            waitUntil { tasks.tasks.value.count { it.status == TaskStatus.SUCCEEDED } == 2 }
            assertEquals(true, saved)
            assertEquals(listOf("Merge the two", "Merge the two"), tasks.tasks.value.map { it.title })
            scope.cancel()
        }

    @Test
    fun what_is_refused_by_a_task_says_why() =
        runComposeUiTest {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val tasks = TaskManager(scope)
            val page =
                object : Screens {
                    override fun list(place: Place): PaneContent? =
                        if (place != Place.ACCOUNTS) {
                            null
                        } else {
                            {
                                val asking = LocalBackgroundAsking.current
                                PageColumn {
                                    TextAction(
                                        PageAction("Ask") {
                                            asking?.ask(title = "Merge the two") {
                                                require(false) { "They are locked" }.let { SaveOutcome.Saved() }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                }
            setContent { AppFrame(listOf(page), Place.ACCOUNTS, tasks = tasks) }

            onNodeWithText("Ask").performClick()
            waitUntil { tasks.tasks.value.any { it.status == TaskStatus.SUCCEEDED } }
            onNodeWithText("They are locked").assertExists()
            onNodeWithText("Close").performClick()
            onNodeWithText("They are locked").assertDoesNotExist()
            scope.cancel()
        }
}
