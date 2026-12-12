@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import com.moneymanager.ui.util.onEnterKeyDown
import kotlin.test.Test
import kotlin.test.assertEquals

private const val CREATE = "+ Create New Thing"
private val FRUIT = listOf("Apple", "Banana", "Cherry")

private class Events {
    var picked: String? = null
    var created = 0
    var submitted = 0
    var dismissed = 0
}

@Composable
private fun Picker(
    events: Events,
    items: List<String> = FRUIT,
    onSubmit: (() -> Unit)? = null,
) {
    var selected by remember { mutableStateOf("") }
    SearchableDropdown(
        selectedText = selected,
        label = "Fruit",
        rows = { query ->
            DropdownRows(
                pinned = listOf(DropdownRow(CREATE) { events.created++ }),
                options =
                    items
                        .filter { matchesQuery(query, it) }
                        .map { item ->
                            DropdownRow(item) {
                                selected = item
                                events.picked = item
                            }
                        },
            )
        },
        onSubmit = onSubmit,
    )
}

private fun ComposeUiTest.field() = onNode(hasSetTextAction())

private fun ComposeUiTest.press(key: Key) {
    field().performKeyInput { pressKey(key) }
    waitForIdle()
}

class SearchableDropdownTest {
    @Test
    fun typingNarrowsTheOptionsAndKeepsTheCreateRow() =
        runMoneyManagerComposeUiTest {
            setContent { Picker(Events()) }

            field().performClick()
            field().performTextInput("an")

            onNodeWithText("Banana").assertIsDisplayed()
            onNodeWithText("Apple").assertDoesNotExist()
            onNodeWithText(CREATE).assertIsDisplayed()
        }

    @Test
    fun aLongListIsCappedAndScrollsUnderTheCreateRow() =
        runMoneyManagerComposeUiTest {
            setContent { Picker(Events(), items = List(MAX_DROPDOWN_OPTIONS + 5) { "Item $it" }) }

            field().performClick()
            onNodeWithText("5 more: type to narrow the list").performScrollTo()

            onNodeWithText("5 more: type to narrow the list").assertIsDisplayed()
            onNodeWithText(CREATE).assertIsDisplayed()
        }

    @Test
    fun enterPicksTheFirstMatchOfTheTypedText() =
        runMoneyManagerComposeUiTest {
            val events = Events()
            setContent { Picker(events, onSubmit = { events.submitted++ }) }

            field().performClick()
            field().performTextInput("an")
            press(Key.Enter)

            assertEquals("Banana", events.picked)
            assertEquals(0, events.submitted)
            onNodeWithText(CREATE).assertDoesNotExist()
        }

    @Test
    fun arrowKeysMoveThroughTheRows() =
        runMoneyManagerComposeUiTest {
            val events = Events()
            setContent { Picker(events) }

            field().performClick()
            press(Key.DirectionDown)
            onNodeWithText(CREATE).assertIsSelected()
            press(Key.DirectionDown)
            press(Key.DirectionDown)
            onNodeWithText("Banana").assertIsSelected()
            press(Key.DirectionUp)
            press(Key.Enter)

            assertEquals("Apple", events.picked)
            assertEquals(0, events.created)
        }

    @Test
    fun enterOnAClosedDropdownSubmits() =
        runMoneyManagerComposeUiTest {
            val events = Events()
            setContent { Picker(events, onSubmit = { events.submitted++ }) }

            field().performClick()
            press(Key.Escape)
            press(Key.Enter)

            assertEquals(1, events.submitted)
            assertEquals(null, events.picked)
        }

    @Test
    fun enterAroundAnOpenMenuLeavesTheKeyToTheMenu() =
        runMoneyManagerComposeUiTest {
            val events = Events()
            setContent {
                Column(Modifier.onEnterKeyDown { events.submitted++ }) {
                    Picker(events)
                }
            }

            field().performClick()
            press(Key.DirectionUp)
            press(Key.Enter)

            assertEquals("Cherry", events.picked)
            assertEquals(0, events.submitted)

            press(Key.Enter)

            assertEquals(1, events.submitted)
        }

    @Test
    fun escapeClosesTheMenuAndNotTheDialog() =
        runMoneyManagerComposeUiTest {
            val events = Events()
            setContent {
                AlertDialog(
                    onDismissRequest = { events.dismissed++ },
                    confirmButton = {},
                    title = { Text("Dialog") },
                    text = { Picker(events) },
                )
            }

            field().performClick()
            onNodeWithText("Apple").assertIsDisplayed()
            press(Key.Escape)

            onNodeWithText("Apple").assertDoesNotExist()
            assertEquals(0, events.dismissed)
        }
}
